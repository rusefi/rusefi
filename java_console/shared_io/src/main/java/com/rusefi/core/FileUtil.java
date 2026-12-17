package com.rusefi.core;

import com.devexperts.logging.Logging;

import java.io.*;
import java.nio.channels.FileChannel;
import java.util.Enumeration;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Minor mess: we also have FileUtils in io
 */
public class FileUtil {
    private static final Logging log = getLogging(FileUtil.class);
    public static final String RUSEFI_SETTINGS_FOLDER = System.getProperty("user.home") + File.separator + ".rusEFI" + File.separator;

    public static void unzip(
        final String zipFileName,
        final File destDir,
        final Predicate<ZipEntry> filter
    ) throws IOException {
        byte[] buffer = new byte[1024];
        try (ZipFile zipFile = new ZipFile(zipFileName)) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry zipEntry = entries.nextElement();
                /**
                 * drama: java API does not have access to file permission meta info
                 * apache commons compress does
                 * https://stackoverflow.com/questions/1050560/maintain-file-permissions-when-extracting-from-a-zip-file-using-jdk-5-api
                 */
                if (filter.test(zipEntry)) {
                    File newFile = newFile(destDir, zipEntry);
                    if (zipEntry.isDirectory()) {
                        if (!newFile.isDirectory()) {
                            log.info("we already have a file with name matching directory name: " + newFile);
                            newFile.delete();
                        }
                        log.info("mkdirs " + newFile);
                        newFile.mkdirs();
                    } else if (contentsEqual(zipFile, zipEntry, newFile)) {
                        log.info("Skipping identical file " + newFile);
                    } else {
                        try (InputStream input = zipFile.getInputStream(zipEntry)) {
                            unzipFile(buffer, input, newFile);
                        }
                    }
                }
            }
        }
        log.info("Unzip " + zipFileName + " to " + destDir + " worked!");
    }

    private static boolean contentsEqual(ZipFile zipFile, ZipEntry zipEntry, File existingFile) throws IOException {
        if (!existingFile.isFile()) {
            return false;
        }

        long entrySize = zipEntry.getSize();
        if (entrySize >= 0 && entrySize != existingFile.length()) {
            return false;
        }

        byte[] archiveBuffer = new byte[8192];
        byte[] existingBuffer = new byte[archiveBuffer.length];
        try (InputStream archiveInput = zipFile.getInputStream(zipEntry);
             InputStream existingInput = new BufferedInputStream(new FileInputStream(existingFile))) {
            int archiveLength;
            while ((archiveLength = archiveInput.read(archiveBuffer)) != -1) {
                int existingLength = readFully(existingInput, existingBuffer, archiveLength);
                if (existingLength != archiveLength) {
                    return false;
                }
                for (int i = 0; i < archiveLength; i++) {
                    if (archiveBuffer[i] != existingBuffer[i]) {
                        return false;
                    }
                }
            }
            return existingInput.read() == -1;
        }
    }

    private static int readFully(InputStream input, byte[] buffer, int length) throws IOException {
        int totalRead = 0;
        while (totalRead < length) {
            int read = input.read(buffer, totalRead, length - totalRead);
            if (read == -1) {
                break;
            }
            totalRead += read;
        }
        return totalRead;
    }

    private static void unzipFile(byte[] buffer, InputStream input, File newFile) throws IOException {
        log.info("Unzipping " + newFile);
        try (FileOutputStream output = new FileOutputStream(newFile)) {
            int len;
            while ((len = input.read(buffer)) > 0) {
                output.write(buffer, 0, len);
            }
        }
    }

    private static File newFile(File destinationDir, ZipEntry zipEntry) throws IOException {
        File destFile = new File(destinationDir, zipEntry.getName());

        String destDirPath = destinationDir.getCanonicalPath();
        String destFilePath = destFile.getCanonicalPath();

        if (!destFilePath.startsWith(destDirPath + File.separator)) {
            throw new IOException("Entry is outside of the target dir: " + zipEntry.getName());
        }

        return destFile;
    }

    public static void close(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // ignored
            }
        }
    }

    public static void copyFile(String sourceFile, String destinationFile) throws IOException {
        FileChannel sourceFileChannel = new FileInputStream(sourceFile).getChannel();
        FileChannel dest = new FileOutputStream(destinationFile).getChannel();
        dest.transferFrom(sourceFileChannel, 0, sourceFileChannel.size());
    }
}
