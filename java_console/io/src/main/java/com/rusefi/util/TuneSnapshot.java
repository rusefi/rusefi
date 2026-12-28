package com.rusefi.util;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;
import com.rusefi.tune.xml.Msq;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.tune.xml.Page;
import jakarta.xml.bind.JAXBException;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;

/** Daily tune backups: reuse matching calibration content, never overwrite an existing file. */
public final class TuneSnapshot {
    private TuneSnapshot() {
    }

    /**
     * The configuration pages as the ECU holds them now, on the link thread; pages the console already has are
     * only confirmed by CRC. Call from a background thread.
     */
    public static Msq read(LinkManager lm, BinaryProtocol bp, IniFileModel ini) throws Exception {
        return read(lm, bp, ini, 60);
    }

    /**
     * Like {@link #read(LinkManager, BinaryProtocol, IniFileModel)}, giving up after {@code timeoutSeconds} or when
     * the calling thread is interrupted. Once given up, no further pages are requested, so the link is free again
     * after the page in flight.
     */
    public static Msq read(LinkManager lm, BinaryProtocol bp, IniFileModel ini, int timeoutSeconds) throws Exception {
        AtomicBoolean abandoned = new AtomicBoolean();
        FutureTask<Msq> read = new FutureTask<>(() -> {
            Map<Integer, ConfigurationImage> pages = new TreeMap<>();
            for (int index = 0; index < ini.getMetaInfo().getnPages(); index++) {
                if (abandoned.get()) {
                    throw new CancellationException("Tune read abandoned");
                }
                int id = ini.getMetaInfo().getPageIdentifier(index);
                byte[] bytes = bp.readCurrentPage(id, ini.getMetaInfo().getPageSize(index));
                if (bytes == null) {
                    throw new IOException("Failed to read tune page " + id);
                }
                // readCurrentPage returns the ECU's raw bytes.  Preserve the byte order declared by
                // the connected firmware's INI when those bytes are decoded into MSQ constants.
                // The one-argument constructor defaults to little-endian and silently byte-swaps
                // every multi-byte scalar exported from big-endian PowerPC targets.
                pages.put(id, rawPage(bytes, bp.getWireByteOrder()));
            }
            if (!pages.containsKey(0)) {
                throw new IOException("Main tune page is missing from the ECU .ini");
            }
            return MsqFactory.valueOf(pages, ini);
        });
        lm.submit(read);
        try {
            return read.get(timeoutSeconds, TimeUnit.SECONDS);
        } finally {
            // Prevent a timed-out queued read from starting later, and stop a running one between pages;
            // never interrupt a wire transaction.
            abandoned.set(true);
            read.cancel(false);
        }
    }

    static ConfigurationImage rawPage(byte[] bytes, java.nio.ByteOrder byteOrder) {
        return new ConfigurationImage(bytes, byteOrder);
    }

    public static Path save(Path directory, Msq tune, LocalDate date) throws IOException {
        Path temporary = Files.createTempFile(directory, ".rusefi_tune_", ".tmp");
        try {
            tune.writeXmlFile(temporary.toString());
            for (int suffix = 0; suffix < Integer.MAX_VALUE; suffix++) {
                Path candidate = directory.resolve(date + (suffix == 0 ? "" : "_" + suffix) + ".msq");
                try {
                    // No REPLACE_EXISTING: also protects against another recorder creating this name.
                    Files.copy(temporary, candidate);
                    return candidate;
                } catch (FileAlreadyExistsException exists) {
                    if (matches(candidate, tune)) {
                        return candidate;
                    }
                }
            }
            throw new IOException("No available tune snapshot name for " + date);
        } catch (JAXBException failure) {
            throw new IOException("Failed to serialize tune snapshot", failure);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Whether the file holds the same calibration as {@code tune}: signature and every page's constants.
     * Comments and console metadata do not count; an unreadable file never matches.
     */
    static boolean matches(Path path, Msq tune) {
        try {
            Msq existing = Msq.readTune(path.toString());
            if (!Objects.equals(existing.versionInfo.getSignature(), tune.versionInfo.getSignature())
                    || existing.page.size() != tune.page.size()) {
                return false;
            }
            for (Page page : tune.page) {
                Page saved = existing.page.stream()
                        .filter(candidate -> Objects.equals(candidate.getNumber(), page.getNumber()))
                        .findFirst().orElse(null);
                if (saved == null || !Objects.equals(saved.getSize(), page.getSize())
                        || !saved.getConstantsAsMap().equals(page.getConstantsAsMap())) {
                    return false;
                }
            }
            return true;
        } catch (JAXBException | IllegalStateException failure) {
            // An unreadable/invalid existing file is not evidence of an identical tune. Preserve it.
            return false;
        }
    }
}
