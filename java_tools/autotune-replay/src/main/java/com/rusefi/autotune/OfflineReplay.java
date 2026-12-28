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
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/** One read-only pass over the log, with the tune held fixed for the whole recording. */
public final class OfflineReplay {
    public static void main(String[] args) throws Exception, IniParsingException {
        if (args.length < 4 || args.length > 5) {
            throw new IllegalArgumentException("Expected firmware.ini tune.msq recording.mlg|recording.msl new-report-directory [labels.properties]");
        }
        IniFileModel ini = IniFileReaderUtil.readIniFileChecked(args[0]);
        Msq msq = Msq.readTune(args[1]);
        if (ini.getSignature() == null || msq.getVersionInfo() == null
                || !ini.getSignature().equals(msq.getVersionInfo().getSignature())) {
            throw new IllegalArgumentException("INI and MSQ signatures differ");
        }
        CsvLogReader log = read(Paths.get(args[2]));
        Map<String, String> labels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (args.length == 5) {
            Properties overrides = new Properties();
            try (Reader source = Files.newBufferedReader(Paths.get(args[4]))) {
                overrides.load(source);
            }
            for (String name : overrides.stringPropertyNames()) {
                labels.put(name, overrides.getProperty(name));
            }
        }
        OfflineAnalysis.writeReport(ini, msq.asImage(ini), log, Paths.get(args[3]), labels);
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
