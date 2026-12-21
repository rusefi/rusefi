package com.rusefi.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FileUtilTest {
    @Test
    void identicalExistingFileIsNotOverwritten(@TempDir Path tempDir) throws IOException {
        byte[] contents = "same contents".getBytes(StandardCharsets.UTF_8);
        Path destination = tempDir.resolve("destination");
        Files.createDirectories(destination);
        Path existingFile = destination.resolve("locked-library.dll");
        Files.write(existingFile, contents);
        Files.setLastModifiedTime(existingFile, FileTime.from(Instant.parse("2000-01-01T00:00:00Z")));
        FileTime originalTimestamp = Files.getLastModifiedTime(existingFile);

        Path archive = tempDir.resolve("update.zip");
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry(existingFile.getFileName().toString()));
            output.write(contents);
            output.closeEntry();
        }

        FileUtil.unzip(archive.toString(), destination.toFile(), entry -> true);

        assertArrayEquals(contents, Files.readAllBytes(existingFile));
        assertEquals(originalTimestamp, Files.getLastModifiedTime(existingFile));
    }

    @Test
    void differentExistingFileIsOverwritten(@TempDir Path tempDir) throws IOException {
        byte[] oldContents = "old contents".getBytes(StandardCharsets.UTF_8);
        byte[] newContents = "new contents".getBytes(StandardCharsets.UTF_8);
        assertEquals(oldContents.length, newContents.length);

        Path destination = tempDir.resolve("destination");
        Files.createDirectories(destination);
        Path existingFile = destination.resolve("library.dll");
        Files.write(existingFile, oldContents);

        Path archive = tempDir.resolve("update.zip");
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry(existingFile.getFileName().toString()));
            output.write(newContents);
            output.closeEntry();
        }

        FileUtil.unzip(archive.toString(), destination.toFile(), entry -> true);

        assertArrayEquals(newContents, Files.readAllBytes(existingFile));
    }
}
