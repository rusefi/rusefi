package com.rusefi.ui.logview;

import com.rusefi.logview.CsvLogReader;
import org.junit.jupiter.api.Test;

import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

class LogChartValidityTest {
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
        chart.setSize(600, 400);
        java.awt.Graphics2D graphics = new BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            chart.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return chart;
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
