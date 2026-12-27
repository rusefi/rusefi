package com.rusefi.autotune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.logview.BinaryLogReader;
import com.rusefi.logview.CsvLogReader;
import com.rusefi.tune.xml.Msq;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/** One read-only pass over the log, with the tune held fixed for the whole recording. */
public final class OfflineReplay {
    public static void main(String[] args) throws Exception, IniParsingException {
        if (args.length != 4) {
            throw new IllegalArgumentException("Expected firmware.ini tune.msq recording.mlg|recording.msl new-report-directory");
        }
        IniFileModel ini = IniFileReaderUtil.readIniFileChecked(args[0]);
        Msq msq = Msq.readTune(args[1]);
        if (ini.getSignature() == null || msq.getVersionInfo() == null
                || !ini.getSignature().equals(msq.getVersionInfo().getSignature())) {
            throw new IllegalArgumentException("INI and MSQ signatures differ");
        }
        CsvLogReader log = read(Paths.get(args[2]));
        OfflineAnalysis.writeReport(ini, msq.asImage(ini), log, Paths.get(args[3]));
    }

    private static CsvLogReader read(Path path) throws IOException {
        if (path.toString().toLowerCase(Locale.ROOT).endsWith(".mlg")) {
            try (InputStream input = new BufferedInputStream(Files.newInputStream(path))) {
                return BinaryLogReader.read(input);
            }
        }
        try (Reader input = Files.newBufferedReader(path)) {
            return CsvLogReader.read(input);
        }
    }
}
