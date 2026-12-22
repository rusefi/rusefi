package com.rusefi.autoupdate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoupdateOutcomeTest {
    @Test
    void detectsOnlyAUsablePendingUpdate(@TempDir Path consoleDirectory) throws IOException {
        File directory = consoleDirectory.toFile();
        File pending = consoleDirectory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();

        assertFalse(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"));
        assertTrue(pending.createNewFile());
        assertFalse(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"));

        Files.write(pending.toPath(), new byte[] {1, 2, 3});
        assertFalse(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"));

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pending.toPath()))) {
            zip.putNextEntry(new ZipEntry("com/rusefi/Launcher.class"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        }
        assertTrue(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"));
        assertFalse(Autoupdate.hasPendingUpdate(directory, Autoupdate.PENDING_CONSOLE_JAR));
    }

    @Test
    void appliedPendingUpdateIsRemovedInsteadOfPromptingAgain(@TempDir Path consoleDirectory) throws IOException {
        File directory = consoleDirectory.toFile();
        Path pending = consoleDirectory.resolve(Autoupdate.PENDING_CONSOLE_JAR);
        Path installed = consoleDirectory.resolve("rusefi_console.jar");
        writeConsoleJar(pending, new byte[] {1, 2, 3});
        writeConsoleJar(installed, new byte[] {4, 5, 6});
        assertTrue(installed.toFile().setLastModified(pending.toFile().lastModified() - 10_000));

        assertTrue(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"),
            "a different staged JAR still waits for a restart");
        assertTrue(Files.exists(pending));

        // finalizePendingUpdate() copied the pending JAR but could not delete it (Windows).
        Files.copy(pending, installed, StandardCopyOption.REPLACE_EXISTING);

        assertFalse(Autoupdate.hasPendingUpdate(directory, "rusefi_console.jar"),
            "an identical staged JAR has already been applied");
        assertFalse(Files.exists(pending), "the applied leftover is cleaned up");
    }

    @Test
    void comparesFileContent(@TempDir Path directory) throws IOException {
        Path a = directory.resolve("a");
        Path b = directory.resolve("b");
        Files.write(a, new byte[] {1, 2, 3});
        Files.write(b, new byte[] {1, 2, 4});
        assertFalse(Autoupdate.hasSameContent(a.toFile(), b.toFile()));
        Files.write(b, new byte[] {1, 2});
        assertFalse(Autoupdate.hasSameContent(a.toFile(), b.toFile()));
        Files.write(b, new byte[] {1, 2, 3});
        assertTrue(Autoupdate.hasSameContent(a.toFile(), b.toFile()));
        assertFalse(Autoupdate.hasSameContent(a.toFile(), directory.resolve("missing").toFile()));
    }

    private static void writeConsoleJar(Path path, byte[] payload) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry("com/rusefi/Launcher.class"));
            zip.write(payload);
            zip.closeEntry();
        }
    }

    @Test
    void bundleIsUpToDateOnlyWhenDownloadMatchesServer(@TempDir Path directory) throws IOException {
        Path installed = directory.resolve("rusefi_console.jar");
        writeConsoleJar(installed, new byte[] {1, 2, 3});
        File bundle = writeBundle(directory, installed);
        long size = bundle.length();
        long modified = bundle.lastModified();

        assertTrue(Autoupdate.isBundleUpToDate(bundle.getPath(), size, modified, installed.toFile()));
        assertFalse(Autoupdate.isBundleUpToDate(bundle.getPath(), size + 1, modified, installed.toFile()));
        assertFalse(Autoupdate.isBundleUpToDate(bundle.getPath(), size, modified + 1000, installed.toFile()));
        assertFalse(Autoupdate.isBundleUpToDate(directory.resolve("missing.zip").toString(), size, modified,
            installed.toFile()));
    }

    /** The bundle was downloaded, but its console JAR did not replace the installed one. */
    @Test
    void issue10892StaleConsoleJarKeepsUpdateAvailable(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        Path installed = directory.resolve("rusefi_console.jar");
        writeConsoleJar(fresh, new byte[] {1, 2, 3});
        writeConsoleJar(installed, new byte[] {4, 5, 6});
        File bundle = writeBundle(directory, fresh);

        assertFalse(Autoupdate.isBundleUpToDate(bundle.getPath(), bundle.length(), bundle.lastModified(),
            installed.toFile()), "the update can be retried");

        // A staged JAR needs a restart, not another download.
        Files.copy(fresh, directory.resolve(Autoupdate.PENDING_CONSOLE_JAR));
        assertTrue(Autoupdate.isBundleUpToDate(bundle.getPath(), bundle.length(), bundle.lastModified(),
            installed.toFile()));
    }

    @Test
    void bundleCheckWithoutAnythingToCompare(@TempDir Path directory) throws IOException {
        Path installed = directory.resolve("rusefi_console.jar");
        writeConsoleJar(installed, new byte[] {1, 2, 3});
        File bundle = writeBundle(directory, installed);
        assertTrue(Autoupdate.isBundleUpToDate(bundle.getPath(), bundle.length(), bundle.lastModified(),
            directory.resolve("missing.jar").toFile()), "running from an IDE");

        // A damaged download must be fetched again.
        Files.write(bundle.toPath(), new byte[] {1, 2, 3});
        assertFalse(Autoupdate.isBundleUpToDate(bundle.getPath(), bundle.length(), bundle.lastModified(),
            installed.toFile()));
    }

    @Test
    void stagesTheBundledConsoleJar(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        writeConsoleJar(fresh, new byte[] {1, 2, 3});
        File bundle = writeBundle(directory, fresh);
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();

        assertEquals(Autoupdate.UpdateOutcome.UPDATED, stage(bundle, "console/rusefi_console.jar", pending));
        assertTrue(Autoupdate.hasSameContent(fresh.toFile(), pending));
    }

    @Test
    void unwritableStagedJarFailsTheUpdate(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        writeConsoleJar(fresh, new byte[] {1, 2, 3});
        File bundle = writeBundle(directory, fresh);
        // A non-empty directory in place of the file cannot be replaced on any platform.
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();
        assertTrue(pending.mkdir());
        assertTrue(new File(pending, "file").createNewFile());

        assertEquals(Autoupdate.UpdateOutcome.FAILED, stage(bundle, "console/rusefi_console.jar", pending));
        assertFalse(pending.isFile());
        assertFalse(new File(pending.getPath() + ".tmp").exists());
    }

    @Test
    void missingConsoleJarEntryFailsTheUpdate(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        writeConsoleJar(fresh, new byte[] {1, 2, 3});
        File bundle = writeBundle(directory, fresh);
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();

        assertEquals(Autoupdate.UpdateOutcome.FAILED, stage(bundle, "console/other_console.jar", pending));
        assertFalse(pending.exists());
    }

    /** A second update in the session that was started from the staged JAR of the first one. */
    @Test
    void updateWhileRunningFromStagedJarIsNotDowngraded(@TempDir Path directory) throws IOException {
        File console = directory.toFile();
        Path pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR);
        Path installed = directory.resolve("rusefi_console.jar");
        Path fresh = directory.resolve("fresh.jar");
        writeConsoleJar(pending, new byte[] {1, 2, 3});
        assertTrue(pending.toFile().setLastModified(System.currentTimeMillis() - 10_000));
        Files.copy(pending, installed, StandardCopyOption.COPY_ATTRIBUTES);
        writeConsoleJar(fresh, new byte[] {4, 5, 6});

        File target = Autoupdate.getConsoleJarUpdateTarget(console, Autoupdate.PENDING_CONSOLE_JAR);
        assertEquals(installed.toFile(), target, "the running JAR is not overwritten");
        assertEquals(Autoupdate.UpdateOutcome.UPDATED,
            stage(writeBundle(directory, fresh), "console/rusefi_console.jar", target));

        assertEquals(installed.toFile(), Autoupdate.getUpdatedConsoleJar(pending.toFile()));
        assertFalse(Autoupdate.hasPendingUpdate(console, "rusefi_console.jar"), "the old staged JAR is not offered");
        assertFalse(Files.exists(pending));
        assertTrue(Autoupdate.hasSameContent(fresh.toFile(), installed.toFile()));
    }

    /** The console was closed instead of using "Restart now", then opened again from rusefi_console.jar. */
    @Test
    void normalStartLeavesTheStagedUpdateWaiting(@TempDir Path directory) throws IOException {
        File installed = directory.resolve("rusefi_console.jar").toFile();
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();
        byte[] oldJar = writeInstalledAndStaged(installed, pending);

        // TODO: current bad behavior, the old console keeps running on every normal start.
        // Opening the console should be enough to finish the update.
        for (int start = 1; start <= 2; start++) {
            Autoupdate.finalizePendingUpdate(installed);
            assertArrayEquals(oldJar, Files.readAllBytes(installed.toPath()), "start " + start);
            assertTrue(Autoupdate.hasPendingUpdate(directory.toFile(), installed.getName()), "start " + start);
        }
    }

    @Test
    void startFromStagedJarInstallsIt(@TempDir Path directory) throws IOException {
        File installed = directory.resolve("rusefi_console.jar").toFile();
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();
        writeInstalledAndStaged(installed, pending);
        byte[] newJar = Files.readAllBytes(pending.toPath());

        Autoupdate.finalizePendingUpdate(pending);

        assertArrayEquals(newJar, Files.readAllBytes(installed.toPath()));
        assertFalse(Autoupdate.hasPendingUpdate(directory.toFile(), installed.getName()));
    }

    /** @return content of the installed JAR, which is older than the staged one */
    private static byte[] writeInstalledAndStaged(File installed, File pending) throws IOException {
        writeConsoleJar(installed.toPath(), new byte[] {1, 2, 3});
        writeConsoleJar(pending.toPath(), new byte[] {4, 5, 6});
        assertTrue(installed.setLastModified(pending.lastModified() - 10_000));
        return Files.readAllBytes(installed.toPath());
    }

    @Test
    void restartRunsTheStagedJar(@TempDir Path directory) throws IOException {
        File installed = directory.resolve("rusefi_console.jar").toFile();
        File pending = Autoupdate.getConsoleJarUpdateTarget(directory.toFile(), installed.getName());
        writeConsoleJar(installed.toPath(), new byte[] {1, 2, 3});
        assertEquals(installed, Autoupdate.getUpdatedConsoleJar(installed));

        writeConsoleJar(pending.toPath(), new byte[] {4, 5, 6});
        assertTrue(installed.setLastModified(pending.lastModified() - 10_000));
        assertEquals(pending, Autoupdate.getUpdatedConsoleJar(installed));
    }

    /** Autoupdate.main() path: the console JAR is unpacked over the installed one. */
    @Test
    void failedLegacyUnzipDamagesInstalledConsoleAndContinues(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        byte[] payload = new byte[200_000];
        new Random(0).nextBytes(payload);
        writeConsoleJar(fresh, payload);
        File bundle = writeBundle(directory, fresh);
        // Invalid compressed data in the middle, so that unpacking fails after a part was written.
        byte[] damaged = Files.readAllBytes(bundle.toPath());
        Arrays.fill(damaged, damaged.length / 4, damaged.length * 3 / 4, (byte) 0xFF);
        Files.write(bundle.toPath(), damaged);

        Path installed = directory.resolve("console").resolve("rusefi_console.jar");
        Files.createDirectories(installed.getParent());
        writeConsoleJar(installed, new byte[] {1, 2, 3});
        byte[] oldJar = Files.readAllBytes(installed);
        List<String> errors = new ArrayList<>();

        // TODO: current bad behavior. A failure should stop the update and keep the old console usable;
        // now the caller cannot tell, unpacks the other files and starts the damaged console.
        Autoupdate.unzipFreshConsole(bundle.getPath(), directory.toFile(),
            entry -> entry.getName().equals("console/rusefi_console.jar"), errors::add);

        assertEquals(1, errors.size());
        assertFalse(Arrays.equals(oldJar, Files.readAllBytes(installed)), "the old console is gone");
        assertThrows(IOException.class, () -> new ZipFile(installed.toFile()).close());
    }

    /** A bundle damaged on disk or in transit, in a way that still unpacks. */
    @Test
    void consoleJarWithWrongChecksumIsStaged(@TempDir Path directory) throws IOException {
        Path fresh = directory.resolve("fresh.jar");
        writeConsoleJar(fresh, new byte[] {1, 2, 3});
        byte[] jar = Files.readAllBytes(fresh);
        CRC32 crc = new CRC32();
        crc.update(jar);
        Path bundle = directory.resolve("bundle.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(bundle))) {
            ZipEntry entry = new ZipEntry("console/rusefi_console.jar");
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(jar.length);
            entry.setCrc(crc.getValue());
            zip.putNextEntry(entry);
            zip.write(jar);
            zip.closeEntry();
        }
        byte[] damaged = Files.readAllBytes(bundle);
        int jarOffset = 30 + "console/rusefi_console.jar".length(); // local file header, then the name
        damaged[jarOffset + jar.length / 2] ^= 1;
        Files.write(bundle, damaged);
        File pending = directory.resolve(Autoupdate.PENDING_CONSOLE_JAR).toFile();

        // TODO: current bad behavior, should be FAILED: the entry checksum is not verified
        assertEquals(Autoupdate.UpdateOutcome.UPDATED,
            stage(bundle.toFile(), "console/rusefi_console.jar", pending));
        assertFalse(Autoupdate.hasSameContent(fresh.toFile(), pending));
    }

    private static Autoupdate.UpdateOutcome stage(File bundle, String entryName, File pending) {
        Autoupdate.DownloadedAutoupdateFileInfo file =
            new Autoupdate.DownloadedAutoupdateFileInfo(bundle.getPath(), bundle.lastModified());
        return Autoupdate.performUpdate(null,
            ignored -> Autoupdate.DownloadResult.updated(file),
            downloaded -> Autoupdate.extractConsoleJar(downloaded.zipFileName, entryName, pending));
    }

    private static File writeBundle(Path directory, Path consoleJar) throws IOException {
        Path bundle = directory.resolve("rusefi_bundle_universal_autoupdate.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(bundle))) {
            zip.putNextEntry(new ZipEntry("console/rusefi_console.jar"));
            zip.write(Files.readAllBytes(consoleJar));
            zip.closeEntry();
        }
        return bundle.toFile();
    }

    @Test
    void checkingAndInstallingAreSeparateOperations() {
        assertEquals(Autoupdate.UpdateOutcome.AVAILABLE,
            Autoupdate.checkForUpdate(null, ignored -> true));
        assertEquals(Autoupdate.UpdateOutcome.UP_TO_DATE,
            Autoupdate.checkForUpdate(null, ignored -> false));
        assertEquals(Autoupdate.UpdateOutcome.FAILED,
            Autoupdate.checkForUpdate(null, ignored -> {
                throw new IOException("check failed");
            }));
    }

    @Test
    void preservesNonDownloadOutcomes() {
        for (Autoupdate.UpdateOutcome outcome : new Autoupdate.UpdateOutcome[] {
            Autoupdate.UpdateOutcome.UP_TO_DATE,
            Autoupdate.UpdateOutcome.SKIPPED,
            Autoupdate.UpdateOutcome.FAILED
        }) {
            AtomicBoolean applied = new AtomicBoolean();
            assertEquals(outcome, Autoupdate.performUpdate(null,
                ignored -> Autoupdate.DownloadResult.of(outcome),
                ignored -> applied.set(true)));
            assertFalse(applied.get());
        }
    }

    @Test
    void reportsSuccessfulApply() {
        Autoupdate.DownloadedAutoupdateFileInfo file =
            new Autoupdate.DownloadedAutoupdateFileInfo("update.zip", 123);
        AtomicBoolean applied = new AtomicBoolean();

        assertEquals(Autoupdate.UpdateOutcome.UPDATED, Autoupdate.performUpdate(null,
            ignored -> Autoupdate.DownloadResult.updated(file),
            downloaded -> applied.set(downloaded == file)));
        assertTrue(applied.get());
    }

    @Test
    void reportsDownloadAndApplyFailures() {
        assertEquals(Autoupdate.UpdateOutcome.FAILED, Autoupdate.performUpdate(null,
            ignored -> {
                throw new IOException("download failed");
            },
            ignored -> {}));

        Autoupdate.DownloadedAutoupdateFileInfo file =
            new Autoupdate.DownloadedAutoupdateFileInfo("update.zip", 123);
        assertEquals(Autoupdate.UpdateOutcome.FAILED, Autoupdate.performUpdate(null,
            ignored -> Autoupdate.DownloadResult.updated(file),
            ignored -> {
                throw new IOException("apply failed");
            }));
    }
}
