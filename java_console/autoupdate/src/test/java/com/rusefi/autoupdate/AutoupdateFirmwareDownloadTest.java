package com.rusefi.autoupdate;

import com.rusefi.core.io.BundleInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoupdateFirmwareDownloadTest {
    private static final String SHA = "cae1680e40511aa8d798edf60f4cb0c95ce3d841";

    @TempDir
    Path tempDir;

    @Test
    void parsesOptionalFirmwareSignatureAndKeepsLegacyRowsUsable() {
        String signature = "rusEFI lts-26lima.2026.10.16.uaefi_pro.1167482973";
        List<FirmwareRollbackResolver.Build> builds = FirmwareRollbackResolver.parseIndex(
            "<a href=\"" + SHA + "/\" data-firmware-signature=\"" + signature + "\">build</a> 2026-10-16 10:00 -\n" +
                "<a href=\"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb/\">legacy</a> 2026-10-15 10:00 -\n" +
                "<a href=\"cccccccccccccccccccccccccccccccccccccccc/\" data-firmware-signature=\"" +
                signature + "\" data-firmware-signature=\"" + signature +
                "\">duplicate</a> 2026-10-14 10:00 -\n" +
                "<a href=\"dddddddddddddddddddddddddddddddddddddddd/\" data-firmware-signature=\"bad&value\">" +
                "malformed</a> 2026-10-13 10:00 -\n" +
                "<a href=\"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee/\" title=' data-firmware-signature=\"" +
                signature + "\" '>title</a> 2026-10-12 10:00 -\n" +
                "<a href=\"ffffffffffffffffffffffffffffffffffffffff/\" data-firmware-signature=\"" +
                signature + "\" data-firmware-signature>bare duplicate</a> 2026-10-11 10:00 -",
            "uaefi_pro", "lts-26lima", "https://example.test/build_server/uaefi_pro/lts-26lima/");

        assertEquals(6, builds.size());
        assertEquals(signature, builds.get(0).getFirmwareSignature());
        assertNull(builds.get(1).getFirmwareSignature());
        assertNull(builds.get(2).getFirmwareSignature(), "duplicate metadata must fail closed");
        assertNull(builds.get(3).getFirmwareSignature(), "malformed metadata must fail closed");
        assertNull(builds.get(4).getFirmwareSignature(), "quoted title text is not an attribute");
        assertNull(builds.get(5).getFirmwareSignature(), "a trailing bare duplicate fails closed");
    }

    @Test
    void fallsBackToObfuscatedZipAndExtractsOnlyFirmware() {
        FirmwareRollbackResolver.Build build = build();
        List<Boolean> attempts = new ArrayList<>();
        List<Integer> progress = new ArrayList<>();

        Autoupdate.FirmwareArtifacts artifacts = Autoupdate.downloadFirmware(
            build, progress::add, ignored -> {}, tempDir,
            (ignoredBuild, destination, obfuscated, progressListener, logger) -> {
                attempts.add(obfuscated);
                progressListener.onPercentage(0);
                progressListener.onPercentage(100);
                if (!obfuscated) {
                    return null;
                }
                return createFirmwareZip(destination.resolve("firmware.zip"));
            });

        assertEquals(Arrays.asList(false, true), attempts);
        assertEquals(Arrays.asList(0, 50, 50, 100), progress);
        assertTrue(artifacts.getSrecPath().isPresent());
        assertTrue(artifacts.getBinPath().isPresent());
        assertEquals("lts-26-test", artifacts.getBundleInfo().getBranchName());
        assertTrue(Files.exists(Paths.get(artifacts.getSrecPath().get())));
        assertTrue(Files.exists(Paths.get(artifacts.getBinPath().get())));
        Path directory = Paths.get(artifacts.getBinPath().get()).getParent();
        assertFalse(Files.exists(directory.resolve("openblt.bin")));
        assertFalse(Files.exists(directory.resolve("console/rusefi_console.jar")));
        assertFalse(Files.exists(directory.resolve("console/release.txt")));
        assertFalse(Files.exists(directory.resolve("bin/wipe/emergency_wipe.srec")));
    }

    @Test
    void returnsEmptyArtifactsWhenBothZipNamesAreUnavailable() {
        List<Boolean> attempts = new ArrayList<>();

        Autoupdate.FirmwareArtifacts artifacts = Autoupdate.downloadFirmware(
            build(), ignored -> {}, ignored -> {}, tempDir,
            (ignoredBuild, destination, obfuscated, progress, logger) -> {
                attempts.add(obfuscated);
                return null;
            });

        assertEquals(Arrays.asList(false, true), attempts);
        assertFalse(artifacts.getSrecPath().isPresent());
        assertFalse(artifacts.getBinPath().isPresent());
    }

    @Test
    void mainSignatureDownloadsDevelopmentObfuscatedFirmware() throws Exception {
        List<Boolean> attempts = new ArrayList<>();
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("main", null, "board-x"), ignored -> {}, ignored -> {}, tempDir.resolve("cache"),
            (info, destination, obfuscated, progress, logger) -> {
                assertEquals("development", info.getBranchName());
                assertEquals("board-x", info.getTarget());
                attempts.add(obfuscated);
                return obfuscated ? obfuscatedSrecZip(destination.resolve("firmware.zip")) : null;
            });

        assertEquals(Arrays.asList(false, true), attempts);
        assertEquals("development", result.getBundleInfo().getBranchName());
        assertTrue(result.getSrecPath().isPresent());
        assertTrue(result.getSrecPath().get().endsWith("_obfuscated.srec"));
    }

    @Test
    void branchDownloadUsesIsolatedNormalizedCacheAndValidatesReleaseMetadata() throws Exception {
        Path root = tempDir.resolve("cache");
        Path active = tempDir.resolve("active");
        Files.createDirectories(active);
        Files.write(active.resolve("rusefi.bin"), new byte[]{1});
        Files.write(active.resolve("release.txt"), "console metadata".getBytes(StandardCharsets.UTF_8));
        BundleInfo wanted = new BundleInfo("master", null, "board-x");
        List<String> urls = new ArrayList<>();
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, root,
            (info, destination, obfuscated, progress, logger) -> {
                urls.add(info.getTarget() + "/" + info.getBranchName() + "/" + obfuscated);
                if (obfuscated) {
                    return null;
                }
                return branchZip(destination.resolve("firmware.zip"), "board-x", "development", "one");
            });
        assertEquals(Arrays.asList("board-x/development/false"), urls);
        assertEquals("development", result.getBundleInfo().getBranchName());
        assertTrue(result.getBinPath().get().startsWith(root.toAbsolutePath().toString()));
        assertTrue(Files.exists(active.resolve("rusefi.bin")));
        assertTrue(Files.exists(active.resolve("release.txt")));
        assertTrue(Arrays.equals(new byte[]{1}, Files.readAllBytes(active.resolve("rusefi.bin"))));
        assertEquals("console metadata", new String(Files.readAllBytes(active.resolve("release.txt")), StandardCharsets.UTF_8));
        assertFalse(Files.exists(active.resolve("firmware.srec")));
    }

    @Test
    void branchDownloadProgressContinuesAcrossPublicAndObfuscatedArchives() throws Exception {
        List<Integer> progress = new ArrayList<>();
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), progress::add, ignored -> {}, tempDir.resolve("cache"),
            (info, destination, obfuscated, listener, logger) -> {
                listener.onPercentage(0);
                listener.onPercentage(100);
                return obfuscated ? branchZip(destination.resolve("obfuscated.zip"), "board-x", "development", "one") : null;
            });

        assertEquals(Arrays.asList(0, 50, 50, 100), progress);
        assertTrue(result.getBinPath().isPresent());
    }

    @Test
    void genericIOExceptionIsNotMisreportedAsConnectivityFailure() {
        List<String> messages = new ArrayList<>();

        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, messages::add, tempDir.resolve("dns-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                throw new IOException("UnknownHostException: updates.example.invalid");
            });

        assertFalse(result.getBinPath().isPresent());
        assertEquals("The firmware download couldn't be read or saved. Check the free disk space and try again.",
            result.getFailureMessage());
        assertEquals(Arrays.asList(result.getFailureMessage()), messages);
    }

    @Test
    void actualDnsFailureShowsExactConnectivityMessageAndDoesNotFallback() {
        List<Boolean> attempts = new ArrayList<>();
        List<String> messages = new ArrayList<>();

        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, messages::add, tempDir.resolve("dns-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                attempts.add(obfuscated);
                throw new UnknownHostException("updates.example.invalid");
            });

        assertFalse(result.getBinPath().isPresent());
        assertEquals(Arrays.asList(false), attempts);
        assertEquals("Couldn't reach the firmware download server. Check your connection and retry.",
            result.getFailureMessage());
        assertEquals(Arrays.asList(result.getFailureMessage()), messages);
    }

    @Test
    void actualTimeoutShowsExactConnectivityMessageAndDoesNotFallback() {
        List<Boolean> attempts = new ArrayList<>();
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, ignored -> {}, tempDir.resolve("timeout-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                attempts.add(obfuscated);
                throw new SocketTimeoutException("read timed out");
            });

        assertEquals(Arrays.asList(false), attempts);
        assertEquals("Couldn't reach the firmware download server. Check your connection and retry.",
            result.getFailureMessage());
    }

    @Test
    void productionResponseRoutingFallsBackOnlyFor404() throws Exception {
        List<Boolean> attempts = new ArrayList<>();

        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, ignored -> {}, tempDir.resolve("404-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                attempts.add(obfuscated);
                if (!Autoupdate.checkFirmwareArchiveResponse(obfuscated ? 200 : 404)) {
                    return null;
                }
                return branchZip(destination.resolve("obfuscated.zip"), "board-x", "development", "one");
            });

        assertEquals(Arrays.asList(false, true), attempts);
        assertTrue(result.getBinPath().isPresent());
    }

    @Test
    void productionResponseRoutingDoesNotFallbackForServerOrAuthorizationErrors() {
        List<Boolean> attempts = new ArrayList<>();
        List<String> messages = new ArrayList<>();

        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, messages::add, tempDir.resolve("server-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                attempts.add(obfuscated);
                Autoupdate.checkFirmwareArchiveResponse(obfuscated ? 200 : 503);
                return null;
            });

        assertFalse(result.getBinPath().isPresent());
        assertEquals(Arrays.asList(false), attempts);
        assertEquals("The firmware download server is temporarily unavailable. Please retry later.",
            result.getFailureMessage());
        assertEquals(Arrays.asList(result.getFailureMessage()), messages);

        List<Boolean> deniedAttempts = new ArrayList<>();
        Autoupdate.FirmwareArtifacts denied = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("master", null, "board-x"), ignored -> {}, ignored -> {}, tempDir.resolve("403-cache"),
            (info, destination, obfuscated, progress, logger) -> {
                deniedAttempts.add(obfuscated);
                Autoupdate.checkFirmwareArchiveResponse(403);
                return null;
            });
        assertEquals(Arrays.asList(false), deniedAttempts);
        assertEquals("Access to firmware download was denied. Check your access and retry.",
            denied.getFailureMessage());
    }

    @Test
    void returnsOnlyUnambiguousMatchingSignatureFromTopLevelBoardIni() throws Exception {
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        String signature = "rusEFI development.2026.02.03.board-x.1234";

        Autoupdate.FirmwareArtifacts matching = downloadWithIni(wanted,
            "[MegaTune]\nsignature = \"" + signature + "\"\n"
                + "[TunerStudio]\nsignature= \"" + signature + "\" ; signature is expected after INI parsing\n"
                + "[Other]\nsignature = \"rusEFI development.2026.02.03.other.1234\"\n");
        assertEquals(signature, matching.getFirmwareSignature());

        for (String ini : Arrays.asList(
            "[MegaTune]\nsignature = \"rusEFI development.2026.02.03.other.1234\"\n",
            "[MegaTune]\nsignature = \"rusEFI lts-26lima.2026.02.03.board-x.1234\"\n",
            "[MegaTune]\nsignature = \"" + signature + "\"\nsignature = \"rusEFI development.2026.02.03.other.1234\"\n",
            "[MegaTune]\nsignature = \"not-a-firmware-signature\"\n",
            "[Other]\nsignature = \"" + signature + "\"\n"
        )) {
            Autoupdate.FirmwareArtifacts noSignature = downloadWithIni(wanted, ini);
            assertNull(noSignature.getFirmwareSignature(), ini);
            assertTrue(noSignature.getBinPath().isPresent(), "INI signature must not change artifact extraction");
        }
    }

    private Autoupdate.FirmwareArtifacts downloadWithIni(BundleInfo wanted, String ini) throws Exception {
        return Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, tempDir.resolve("ini-" + Math.abs(ini.hashCode())),
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : branchZipWithIni(destination.resolve("firmware.zip"), "board-x", "development", ini));
    }

    @Test
    void devMetadataUsesBoardSpecificUpdaterUrlAndPublicThenObfuscatedNames() throws Exception {
        List<String> requests = new ArrayList<>();
        long published = 1_800_000_000_000L;
        long result = Autoupdate.getDevFirmwareLastModified("uaefi_pro", "master", "https://updates.test",
            (baseUrl, zipName) -> {
                requests.add(baseUrl + zipName);
                if (!zipName.contains("obfuscated")) {
                    return new Autoupdate.FirmwareZipMetadata(404, "text/html", 0);
                }
                return new Autoupdate.FirmwareZipMetadata(200, "application/zip", published);
            });

        assertEquals(published, result);
        assertEquals(Arrays.asList(
            "https://updates.test/autoupdate/rusefi_bundle_uaefi_pro_autoupdate.zip",
            "https://updates.test/autoupdate/rusefi_bundle_uaefi_pro_obfuscated_public_autoupdate.zip"), requests);
    }

    @Test
    void devMetadataRejectsOtherBranchesAndDoesNotFallBackToAnotherBoard() {
        List<String> requests = new ArrayList<>();
        assertThrows(IOException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "lts-26lima", "https://updates.test",
            (baseUrl, zipName) -> {
                requests.add(baseUrl + zipName);
                return new Autoupdate.FirmwareZipMetadata(200, "application/zip", 1_800_000_000_000L);
            }));
        assertTrue(requests.isEmpty());

        Autoupdate.DevFirmwareMetadataException failure = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> {
                requests.add(baseUrl + zipName);
                throw new IOException("missing board bundle");
            }));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.CONNECTION_FAILED, failure.getFailure());
        assertTrue(requests.stream().allMatch(url -> url.contains("uaefi_pro")));
        assertTrue(requests.stream().noneMatch(url -> url.contains("other_board")));
    }

    @Test
    void rejectsHtmlResponseEvenWhenItHasLastModifiedAndNeverFallsBackToAnotherVariant() {
        long errorPageDate = 1_800_000_000_000L;
        List<String> names = new ArrayList<>();
        Autoupdate.DevFirmwareMetadataException failure = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> {
                names.add(zipName);
                return new Autoupdate.FirmwareZipMetadata(200, "text/html", errorPageDate);
            }));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.INVALID_SERVER_RESPONSE, failure.getFailure());
        assertEquals(1, names.size());
    }

    @Test
    void missingPublicLastModifiedDoesNotSelectDifferentObfuscatedBuild() {
        List<String> names = new ArrayList<>();
        long obfuscatedDate = 1_800_000_000_000L;
        Autoupdate.DevFirmwareMetadataException failure = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> {
                names.add(zipName);
                return zipName.contains("obfuscated")
                    ? new Autoupdate.FirmwareZipMetadata(200, "application/zip", obfuscatedDate)
                    : new Autoupdate.FirmwareZipMetadata(200, "application/zip", 0);
            }));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.NO_PUBLICATION_DATE, failure.getFailure());
        assertEquals(1, names.size(), "public bundle succeeded, so do not infer obfuscated metadata instead");
    }

    @Test
    void missingBothBoardBundlesIsDistinguishedFromMetadataTransportFailure() {
        Autoupdate.DevFirmwareMetadataException failure = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> new Autoupdate.FirmwareZipMetadata(404, "text/html", 0)));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.DOWNLOAD_NOT_FOUND, failure.getFailure());
    }

    @Test
    void fallsBackToObfuscatedOnlyWhenPublicBundleIsNotFound() throws Exception {
        List<String> names = new ArrayList<>();
        long obfuscatedDate = 1_800_000_000_000L;
        long result = Autoupdate.getDevFirmwareLastModified("uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> {
                names.add(zipName);
                return zipName.contains("obfuscated")
                    ? new Autoupdate.FirmwareZipMetadata(200, "application/zip; charset=binary", obfuscatedDate)
                    : new Autoupdate.FirmwareZipMetadata(404, "text/html", 0);
            });
        assertEquals(obfuscatedDate, result);
        assertEquals(2, names.size());
    }

    @Test
    void authorizationOrServerErrorsDoNotTriggerObfuscatedFallback() {
        List<String> names = new ArrayList<>();
        Autoupdate.DevFirmwareMetadataException failure = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> {
                names.add(zipName);
                return new Autoupdate.FirmwareZipMetadata(503, "text/html", 0);
            }));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.SERVER_UNAVAILABLE, failure.getFailure());
        assertEquals(1, names.size());

        Autoupdate.DevFirmwareMetadataException denied = assertThrows(
            Autoupdate.DevFirmwareMetadataException.class, () -> Autoupdate.getDevFirmwareLastModified(
            "uaefi_pro", "development", "https://updates.test",
            (baseUrl, zipName) -> new Autoupdate.FirmwareZipMetadata(403, "text/html", 0)));
        assertEquals(Autoupdate.DevFirmwareMetadataFailure.ACCESS_DENIED, denied.getFailure());
    }

    @Test
    void mismatchedMetadataReturnsEmptyWithoutExtractingArtifacts() throws Exception {
        Path root = tempDir.resolve("cache");
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("lts-26lima", null, "board-x"), ignored -> {}, ignored -> {}, root,
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : branchZip(destination.resolve("firmware.zip"), "board-x", "development", "one"));
        assertFalse(result.getBinPath().isPresent());
        assertFalse(Files.exists(root.resolve("board-x/lts-26lima/rusefi.bin")));
    }

    @Test
    void resolvesPackagedObfuscatedSrecWithoutPublicBin() throws Exception {
        Path root = tempDir.resolve("obfuscated-cache");
        Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
            new BundleInfo("development", null, "board-x"), ignored -> {}, ignored -> {}, root,
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : obfuscatedSrecZip(destination.resolve("firmware.zip")));
        assertTrue(result.getSrecPath().isPresent());
        assertFalse(result.getBinPath().isPresent());
        assertEquals("development", result.getBundleInfo().getBranchName());
    }

    @Test
    void acceptsKansasLegacySrecForBoardProvenByReleaseMetadata() throws Exception {
        for (boolean obfuscated : Arrays.asList(false, true)) {
            Path root = tempDir.resolve("kansas-legacy-" + obfuscated);
            Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(
                new BundleInfo("lts-25kansas", null, "board-x"), ignored -> {}, ignored -> {}, root,
                (info, destination, obfuscatedRequest, progress, logger) -> obfuscatedRequest == obfuscated
                    ? legacyKansasZip(destination.resolve("firmware.zip"), obfuscated) : null);
            assertTrue(result.getSrecPath().isPresent());
            assertFalse(result.getBinPath().isPresent());
            assertEquals("board-x", result.getBundleInfo().getTarget());
        }
    }

    @Test
    void validatesNamedBinIdentityAndAllowsOnlyCanonicalLegacyBin() throws Exception {
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        for (String name : Arrays.asList(
            "rusefi_development_2026-02-03_board-x_1234_hash.bin",
            "rusefi.bin")) {
            Autoupdate.FirmwareArtifacts valid = Autoupdate.downloadFirmwareForBranch(wanted,
                ignored -> {}, ignored -> {}, tempDir.resolve("valid-bin-" + name.hashCode()),
                (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                    : binOnlyZip(destination.resolve("firmware.zip"), name));
            assertTrue(valid.getBinPath().isPresent(), name);
        }
        for (String name : Arrays.asList(
            "rusefi_development_2026-02-03_other-board_1234_hash.bin",
            "rusefi_lts-25kansas_2026-02-03_board-x_1234_hash.bin",
            "rusefi_other.bin")) {
            Autoupdate.FirmwareArtifacts invalid = Autoupdate.downloadFirmwareForBranch(wanted,
                ignored -> {}, ignored -> {}, tempDir.resolve("invalid-bin-" + name.hashCode()),
                (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                    : binOnlyZip(destination.resolve("firmware.zip"), name));
            assertFalse(invalid.getBinPath().isPresent(), name);
        }
    }

    @Test
    void identicalZipReuseDoesNotRewriteSelectedFileAndCorruptCacheFailsClosed() throws Exception {
        Path root = tempDir.resolve("immutable-cache");
        Files.createDirectories(root.resolve("board-x/development"));
        Path zip = branchZip(root.resolve("board-x/development/firmware.zip"), "board-x", "development", "one");
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        Autoupdate.BranchFirmwareZipDownloader downloader = (info, destination, obfuscated, progress, logger) -> obfuscated ? null : zip;
        Autoupdate.FirmwareArtifacts first = Autoupdate.downloadFirmwareForBranch(wanted, ignored -> {}, ignored -> {}, root, downloader);
        Path bin = Paths.get(first.getBinPath().get());
        byte[] selectedBytes = Files.readAllBytes(bin);
        FileTime selectedTime = Files.getLastModifiedTime(bin);
        Autoupdate.FirmwareArtifacts repeated = Autoupdate.downloadFirmwareForBranch(wanted, ignored -> {}, ignored -> {}, root, downloader);
        assertEquals(first.getBinPath(), repeated.getBinPath());
        assertEquals(selectedTime, Files.getLastModifiedTime(bin));
        assertTrue(Arrays.equals(selectedBytes, Files.readAllBytes(bin)));

        Files.write(bin, "corrupt".getBytes(StandardCharsets.UTF_8));
        byte[] corruptBytes = Files.readAllBytes(bin);
        FileTime corruptTime = Files.getLastModifiedTime(bin);
        Autoupdate.FirmwareArtifacts refused = Autoupdate.downloadFirmwareForBranch(wanted, ignored -> {}, ignored -> {}, root, downloader);
        assertFalse(refused.getBinPath().isPresent());
        assertTrue(Arrays.equals(corruptBytes, Files.readAllBytes(bin)));
        assertEquals(corruptTime, Files.getLastModifiedTime(bin));
    }

    @Test
    void identicalLargeArtifactReuseDoesNotDependOnStreamReadChunkSizes() throws Exception {
        Path root = tempDir.resolve("large-cache");
        Files.createDirectories(root);
        java.util.Random random = new java.util.Random(1234);
        StringBuilder contents = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            contents.append((char) (32 + random.nextInt(95)));
        }
        Path zip = branchZip(root.resolve("firmware.zip"), "board-x", "development", contents.toString());
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        Autoupdate.BranchFirmwareZipDownloader downloader = (info, destination, obfuscated, progress, logger) -> zip;
        Autoupdate.FirmwareArtifacts first = Autoupdate.downloadFirmwareForBranch(
            wanted, ignored -> {}, ignored -> {}, root, downloader);
        Autoupdate.FirmwareArtifacts repeated = Autoupdate.downloadFirmwareForBranch(
            wanted, ignored -> {}, ignored -> {}, root, downloader);
        assertTrue(first.getBinPath().isPresent());
        assertEquals(first.getBinPath(), repeated.getBinPath());
    }

    @Test
    void historicalDownloadReturnsEmptyForMalformedMetadataAndInvalidZipPaths() throws Exception {
        for (boolean invalidPath : Arrays.asList(false, true)) {
            Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmware(build(), ignored -> {}, ignored -> {},
                tempDir.resolve("historical" + invalidPath), (ignoredBuild, destination, obfuscated, progress, logger) ->
                    historicalMalformedZip(destination.resolve("firmware.zip"), invalidPath));
            assertFalse(result.getBinPath().isPresent());
            assertFalse(result.getSrecPath().isPresent());
            assertEquals("The downloaded firmware didn't pass the safety check. Please download it again.",
                result.getFailureMessage());
        }
    }

    @Test
    void selectedArtifactsRemainImmutableAcrossBuildsAndFallbackStaysOnBranch() throws Exception {
        Path root = tempDir.resolve("cache");
        List<Boolean> attempts = new ArrayList<>();
        Autoupdate.BranchFirmwareZipDownloader downloader = (info, destination, obfuscated, progress, logger) -> {
            attempts.add(obfuscated);
            if (!obfuscated) {
                return null;
            }
            return branchZip(destination.resolve("firmware-" + attempts.size() + ".zip"), "board-x", "development", "build-" + attempts.size());
        };
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        Autoupdate.FirmwareArtifacts first = Autoupdate.downloadFirmwareForBranch(wanted, ignored -> {}, ignored -> {}, root, downloader);
        byte[] firstBytes = Files.readAllBytes(Paths.get(first.getBinPath().get()));
        Autoupdate.FirmwareArtifacts second = Autoupdate.downloadFirmwareForBranch(wanted, ignored -> {}, ignored -> {}, root, downloader);
        assertFalse(first.getBinPath().get().equals(second.getBinPath().get()));
        assertEquals("build-2", new String(Files.readAllBytes(Paths.get(first.getBinPath().get())), StandardCharsets.UTF_8));
        assertEquals("build-4", new String(Files.readAllBytes(Paths.get(second.getBinPath().get())), StandardCharsets.UTF_8));
        assertTrue(firstBytes.length > 0);
        assertEquals(Arrays.asList(false, true, false, true), attempts);
    }

    @Test
    void rejectsMissingOrMismatchedMetadataDuplicateCandidatesAndTraversal() throws Exception {
        Path root = tempDir.resolve("cache");
        BundleInfo wanted = new BundleInfo("development", null, "board-x");
        for (String entry : Arrays.asList("../escape.bin", "/absolute.bin", "C:/absolute.bin", "C:\\absolute.bin")) {
            Autoupdate.FirmwareArtifacts result = Autoupdate.downloadFirmwareForBranch(wanted,
                ignored -> {}, ignored -> {}, root.resolve(entry.hashCode() + ""),
                (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                    : unsafeZip(destination.resolve("firmware.zip"), entry));
            assertFalse(result.getBinPath().isPresent(), entry);
        }
        Autoupdate.FirmwareArtifacts missing = Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, root.resolve("missing"),
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : zipWithoutMetadata(destination.resolve("firmware.zip")));
        assertFalse(missing.getBinPath().isPresent());
        Autoupdate.FirmwareArtifacts wrongSrec = Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, root.resolve("wrong-srec"),
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : branchZip(destination.resolve("firmware.zip"), "board-x", "development", "one", "other-board"));
        assertFalse(wrongSrec.getBinPath().isPresent());
        assertFalse(Files.exists(root.resolve("wrong-srec/board-x/development/rusefi.bin")));
        Autoupdate.FirmwareArtifacts duplicate = Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, root.resolve("duplicates"),
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : duplicateZip(destination.resolve("firmware.zip")));
        assertFalse(duplicate.getBinPath().isPresent());
        Autoupdate.FirmwareArtifacts duplicateMetadata = Autoupdate.downloadFirmwareForBranch(wanted,
            ignored -> {}, ignored -> {}, root.resolve("duplicate-metadata"),
            (info, destination, obfuscated, progress, logger) -> obfuscated ? null
                : duplicateMetadataZip(destination.resolve("firmware.zip")));
        assertFalse(duplicateMetadata.getBinPath().isPresent());
    }

    private static Path branchZip(Path zip, String platform, String branch, String binContents) throws IOException {
        return branchZip(zip, platform, branch, binContents, platform);
    }

    private static Path branchZip(Path zip, String platform, String branch, String binContents, String srecPlatform) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=" + platform + "\nrelease=" + branch + "\n");
            add(output, "rusefi_" + branch + "_2026-02-03_" + srecPlatform + "_1234_hash_update.srec");
            add(output, "rusefi.bin", binContents);
            add(output, "openblt.bin");
        }
        return zip;
    }

    private static Path branchZipWithIni(Path zip, String platform, String branch, String... inis) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=" + platform + "\nrelease=" + branch + "\n");
            add(output, "rusefi_" + branch + "_2026-02-03_" + platform + "_1234_hash_update.srec");
            add(output, "rusefi.bin");
            for (int i = 0; i < inis.length; i++) {
                add(output, i == 0 ? "rusefi_board-x.ini" : "rusefi_other-board.ini", inis[i]);
            }
            add(output, "unrelated.ini",
                "[MegaTune]\nsignature = \"rusEFI development.2026.02.03.other.1234\"\n");
        }
        return zip;
    }

    private static Path duplicateZip(Path zip) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=development\n");
            add(output, "rusefi.bin", "one");
            add(output, "rusefi_other.bin", "two");
        }
        return zip;
    }

    private static Path duplicateMetadataZip(Path zip) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=development\n");
            add(output, "console/releasz.txt", "platform=board-x\nrelease=development\n");
            add(output, "rusefi.bin");
        }
        // ZipOutputStream forbids duplicate names; replace equal-length header names after writing.
        String bytes = new String(Files.readAllBytes(zip), StandardCharsets.ISO_8859_1);
        Files.write(zip, bytes.replace("console/releasz.txt", "console/release.txt")
            .getBytes(StandardCharsets.ISO_8859_1));
        return zip;
    }

    private static Path legacyKansasZip(Path zip, boolean obfuscated) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=lts-25kansas\n");
            add(output, obfuscated
                ? "rusefi-lts-25kansas_2026-02-03_8849742d4267db6407b1400ae917a1ed39795d32_obfuscated.srec"
                : "rusefi_lts-25kansas_2026-02-03_8849742d4267db6407b1400ae917a1ed39795d32.srec");
        }
        return zip;
    }

    private static Path binOnlyZip(Path zip, String binName) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=development\n");
            add(output, binName);
        }
        return zip;
    }

    private static Path historicalMalformedZip(Path zip, boolean invalidPath) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", invalidPath
                ? "platform=uaefi-121\nrelease=lts-26-test\n"
                : "platform=uaefi-121\nrelease=lts-26-test\nkey=" + '\\' + "uZZZZ\n");
            add(output, invalidPath ? "bad\u0000name.bin" : "rusefi.bin");
        }
        return zip;
    }

    private static Path unsafeZip(Path zip, String entry) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=development\n");
            add(output, entry);
        }
        return zip;
    }

    private static Path zipWithoutMetadata(Path zip) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "rusefi.bin");
        }
        return zip;
    }

    private static Path obfuscatedSrecZip(Path zip) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "console/release.txt", "platform=board-x\nrelease=development\n");
            add(output, "rusefi-development_2026-02-03_board-x_1234_8849742d4267db6407b1400ae917a1ed39795d32_obfuscated.srec");
        }
        return zip;
    }

    private static FirmwareRollbackResolver.Build build() {
        String html = "<a href=\"" + SHA + "/\">build</a> 2026-07-23 19:26 -";
        return FirmwareRollbackResolver.parseIndex(html, "uaefi-121", "lts-26-test",
            "https://example.test/build_server/lts/uaefi-121/lts-26-test/").get(0);
    }

    private static Path createFirmwareZip(Path zip) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip))) {
            add(output, "rusefi_lts-26-test_2026-02-03_uaefi-121_1234_hash_update.srec");
            add(output, "rusefi.bin");
            add(output, "openblt.bin");
            add(output, "console/release.txt", "platform=uaefi-121\nrelease=lts-26-test\n");
            add(output, "console/rusefi_console.jar");
            add(output, "bin/wipe/emergency_wipe.srec");
        }
        return zip;
    }

    private static void add(ZipOutputStream output, String name) throws IOException {
        add(output, name, name);
    }

    private static void add(ZipOutputStream output, String name, String contents) throws IOException {
        output.putNextEntry(new ZipEntry(name));
        output.write(contents.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
