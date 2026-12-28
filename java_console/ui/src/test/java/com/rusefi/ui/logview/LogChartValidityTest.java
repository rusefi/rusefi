package com.rusefi.ui.logview;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.logview.CsvLogReader;
import com.rusefi.logview.LogFiles;
import com.rusefi.sensor_logs.BinarySensorLog;
import com.rusefi.sensor_logs.CustomBinaryLogEntry;
import com.rusefi.sensor_logs.SensorLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.StringReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LogChartValidityTest {
    @TempDir
    Path tempDir;

    private IniFileModel labelledIni() throws IOException {
        String template = Files.readString(Path.of("../../firmware/tunerstudio/tunerstudio.template.ini"));
        String coolantValidity = template.lines().filter(line -> line.trim().startsWith("coolantValid ="))
                .findFirst().orElseThrow();
        Path file = tempDir.resolve("validity.ini");
        Files.writeString(file, "[MegaTune]\nsignature = test\n[Constants]\npageSize = 0\n"
                + "pageReadCommand = R\nochBlockSize = 9\n[OutputChannels]\n"
                + "coolant = scalar, F32, 0, \"deg C\", 1, 0\n"
                + "isCltError = bits, U08, 4, [0:0]\n"
                + "RPMValue = scalar, F32, 5, \"rpm\", 1, 0\n"
                + "RPMValueValid = bits, U08, 4, [1:1]\n"
                + "coolantTemperatureValid = { coolantValid }\n"
                + "cycleValid = { otherCycleValid }\notherCycleValid = { cycleValid }\n"
                + coolantValidity + "\n[Datalog]\n"
                + "entry = coolant, \"CLT\", float, \"%.2f\"\n"
                + "entry = isCltError, \"Error: CLT\", int, \"%d\"\n"
                + "entry = RPMValue, \"RPM\", float, \"%.2f\"\n"
                + "entry = RPMValueValid, \"Valid: Rpm\", int, \"%d\"\n");
        return IniFileReaderUtil.readIniFile(file.toString());
    }

    @Test
    void recordedLabelsAndDerivedCoolantValidityReachTheChart() throws IOException {
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tCLT\tError: CLT\tRPM\tValid: Rpm\n"
                + "s\tdeg C\t\trpm\t\n0\t93\t0\t800\t1\n1\t93\t0\t800\t1\n"
                + "2\t0\t1\t0\t0\n3\t95\t0\t900\t1\n4\t95\t0\t900\t1\n"));
        LogViewerPanel panel = new LogViewerPanel(log, "recording.msl", new ChartSettings(),
                new SignalLists(), new SidebarState(), labelledIni(), null);
        LogChart chart = panel.chart();
        panel.toggle(1);
        paint(chart);
        assertEquals(2, runs(chart), "the CLT plot has a gap rather than a line at zero");
        assertEquals(93, chart.traceValue(0, 1));
        assertTrue(Double.isNaN(chart.traceValue(2, 1)), "CLT error makes the derived validity false");
        assertTrue(Double.isNaN(chart.traceValue(2, 3)), "RPM uses the recorded Valid: Rpm column");
        assertEquals(95, chart.traceValue(3, 1));
        chart.chartSettings().setSmoothingWindowSeconds(100);
        assertEquals(93, chart.traceValue(0, 1));
        assertTrue(Double.isNaN(chart.traceValue(2, 1)));
        assertEquals(95, chart.traceValue(3, 1), "smoothing cannot bridge derived invalidity");
        assertEquals(2, runs(chart));
        assertEquals(0, log.value(2, 1), "recorded values stay unchanged");
    }

    @Test
    void consoleBinaryRecordingRetainsEnoughInformationForValidity() throws IOException {
        IniFileModel ini = labelledIni();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int[] row = {0};
        BinarySensorLog<CustomBinaryLogEntry> recorder = new BinarySensorLog<>(entry -> {
            switch (entry.getChannel()) {
                case "coolant": return row[0] == 1 ? 0.0 : 93.0;
                case "isCltError": return row[0] == 1 ? 1.0 : 0.0;
                case "RPMValue": return row[0] == 1 ? 0.0 : 800.0;
                case "RPMValueValid": return row[0] == 1 ? 0.0 : 1.0;
                default: throw new AssertionError(entry.getChannel());
            }
        }, SensorLogger.getOutputChannels(ini), bytes);
        for (; row[0] < 3; row[0]++) {
            recorder.writeSensorLogLineChecked();
        }
        recorder.close();
        CsvLogReader log = LogFiles.read(new ByteArrayInputStream(bytes.toByteArray()), "recording.mlg");
        assertEquals("CLT", log.name(1));
        assertEquals("Error: CLT", log.name(2));
        LogValidity validity = new LogValidity(log, ini);
        for (int sample = 0; sample < 3; sample++) {
            assertEquals(sample == 1, validity.isInvalid(sample, 1));
            assertEquals(sample == 1, validity.isInvalid(sample, 3));
        }
    }

    @Test
    void derivedAliasesUseOnlyKnownRecordedInputsAndHandleCycles() throws IOException {
        IniFileModel ini = labelledIni();
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tcoolantTemperature\terror: clt\tcycle\n"
                + "s\tdeg C\t\t\n0\t0\t1\t0\n1\t0\t\t0\n2\t93\t0\t0\n"));
        LogValidity validity = new LogValidity(log, ini);
        assertTrue(validity.isInvalid(0, 1), "nested alias resolves the recorded error label ignoring case");
        assertFalse(validity.isInvalid(1, 1), "missing error sample stays unknown");
        assertFalse(validity.isInvalid(2, 1));
        assertFalse(validity.isInvalid(0, 3), "cyclic expressions stay unknown");
        assertFalse(new LogValidity(log, null).isInvalid(0, 1), "label mapping needs the matching INI");
        CsvLogReader missing = CsvLogReader.read(new StringReader("Time\tCLT\ns\tdeg C\n0\t0\n1\t0\n"));
        assertFalse(new LogValidity(missing, ini).isInvalid(0, 1), "unrecorded error input stays unknown");
    }

    @Test
    void recordedValidityTakesPrecedenceOverAnIniExpression() throws IOException {
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tCLT\tcoolantValid\tError: CLT\n"
                + "s\tdeg C\t\t\n0\t93\t1\t1\n1\t0\t0\t0\n"));
        LogValidity validity = new LogValidity(log, labelledIni());
        assertFalse(validity.isInvalid(0, 1));
        assertTrue(validity.isInvalid(1, 1));
    }

    private static CsvLogReader log(String validityName) throws IOException {
        return CsvLogReader.read(new StringReader("Time\tOilPressure\t" + validityName + "\n"
                + "s\tkPa\t\n"
                + "0\t10\t1\n1\t10\t1\n2\t-1000\t0\n3\t30\t1\n4\t30\t1\n"));
    }

    private static LogChart chart(CsvLogReader log, double smoothing) {
        ChartSettings settings = new ChartSettings();
        settings.setSmoothingWindowSeconds(smoothing);
        PlotLayout layout = new PlotLayout(log.fieldCount());
        layout.add(1);
        LogChart chart = new LogChart(log, layout, settings);
        paint(chart);
        return chart;
    }

    private static void paint(LogChart chart) {
        chart.setSize(600, 400);
        java.awt.Graphics2D graphics = new BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            chart.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }

    private static int runs(LogChart chart) {
        int count = 0;
        double[] point = new double[6];
        for (PathIterator path = chart.tracePath(1).getPathIterator(null); !path.isDone(); path.next()) {
            if (path.currentSegment(point) == PathIterator.SEG_MOVETO) {
                count++;
            }
        }
        return count;
    }

    @Test
    void validityBreaksTheLineWithoutChangingRecordedSamples() throws IOException {
        CsvLogReader log = log("oilpressureVALID");
        LogChart chart = chart(log, 0);
        assertEquals(2, runs(chart), "the trace resumes with a new run after the invalid sample");
        assertTrue(Double.isNaN(chart.traceValue(2, 1)), "invalid reading is not drawn");
        assertEquals(ValueFormat.NONE, chart.cursorText(2, 1), "no cursor dot/value on the missing trace");
        assertEquals(10, chart.traceValue(1, 1));
        assertEquals(30, chart.traceValue(3, 1));
        assertEquals(-1000, log.value(2, 1), "the recorded value is retained");
        assertEquals(0, log.value(2, 2));
    }

    @Test
    void smoothingCannotBridgeInvalidSamplesOrIncludeThemInNeighbours() throws IOException {
        CsvLogReader log = log("OilPressureValid");
        LogChart chart = chart(log, 100);
        assertEquals(2, runs(chart));
        assertTrue(Double.isNaN(chart.traceValue(2, 1)));
        for (int sample : new int[]{0, 1, 3, 4}) {
            assertEquals(log.value(sample, 1), chart.traceValue(sample, 1),
                    "even a wide smoothing window stays within each valid run");
        }
        chart.chartSettings().setSmoothingWindowSeconds(0);
        assertEquals(2, runs(chart), "switching back to raw keeps the gap");
        assertTrue(Double.isNaN(chart.traceValue(2, 1)));
    }

    @Test
    void missingOrUnrelatedValidityColumnDoesNotHideSamples() throws IOException {
        for (String name : new String[]{"OtherValid", "isOilPressureValid", "OilPressureValidExtra"}) {
            LogChart chart = chart(log(name), 0);
            assertEquals(1, runs(chart), name);
            assertEquals(-1000, chart.traceValue(2, 1), name);
        }
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tOilPressure\ns\tkPa\n0\t0\n1\t1\n"));
        assertEquals(1, runs(chart(log, 0)), "older logs have no validity column");
    }

    @Test
    void onlyFalseFlagsHideSamplesAndZeroCanBeAValidReading() throws IOException {
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tOilPressure\tOilPressureValid\n"
                + "s\tkPa\t\n0\t0\t1\n1\t0\t\n2\t0\t2\n3\t0\t-1\n4\t0\t0\n"));
        LogChart chart = chart(log, 0);
        for (int sample = 0; sample < 4; sample++) {
            assertEquals(0, chart.traceValue(sample, 1), "unknown and nonzero flags do not hide values");
        }
        assertTrue(Double.isNaN(chart.traceValue(4, 1)));
        assertEquals(1, runs(chart));
        assertEquals(0, chart.traceValue(4, 2), "the validity flag itself remains inspectable");
    }

    @Test
    void entirelyInvalidTraceHasNoPath() throws IOException {
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tOilPressure\tOilPressureValid\n"
                + "s\tkPa\t\n0\t10\t0\n1\t20\t0\n2\t30\t0\n"));
        for (double smoothing : new double[]{0, 100}) {
            LogChart chart = chart(log, smoothing);
            assertTrue(chart.tracePath(1).getPathIterator(null).isDone());
        }
    }

    @Test
    void denseSamplesStillBreakTheLineWithinOnePixelColumn() throws IOException {
        CsvLogReader log = CsvLogReader.read(new StringReader("Time\tOilPressure\tOilPressureValid\n"
                + "s\tkPa\t\n0\t10\t1\n0.00001\t11\t1\n0.00002\t0\t0\n"
                + "0.00003\t20\t1\n0.00004\t21\t1\n10\t22\t1\n"));
        assertEquals(2, runs(chart(log, 0)), "pixel-column aggregation must not join across invalid samples");
    }
}
