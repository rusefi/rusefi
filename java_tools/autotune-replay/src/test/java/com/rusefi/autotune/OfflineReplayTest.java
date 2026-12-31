package com.rusefi.autotune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Replays synthetic and recorded logs to check filtering, per-bank proposals and preservation of the input tune. */
class OfflineReplayTest {
    @TempDir Path temp;

    private static Path resource(String name) throws Exception {
        return Paths.get(OfflineReplayTest.class.getResource("/" + name).toURI());
    }

    private String[] args(Path log) throws Exception {
        return new String[]{resource("january.ini").toString(), resource("january_tune.msq").toString(),
            log.toString(), temp.resolve("report").toString()};
    }

    private List<String> report(String name) throws Exception {
        return Files.readAllLines(temp.resolve("report").resolve(name + ".csv"));
    }

    @Test
    void steadyLeanLogChangesOnlyOneCellAndPreservesInput() throws Exception, IniParsingException {
        // RPM uses the datalog label. The INI derives EGO from STFT and selects AFR or lambda inline.
        String header = "Time RPM MAPValue TPSValue coolant VBatt deltaTps veTableYAxis afrTableYAxis "
            + "currentVe lambdaValue afrGasolineScale targetLambda stftCorrection1 ltftCorrecting ltftCorrection1 "
            + "running_postCrankingFuelCorrection wallFuelCorrection running_fuel totalFuelCorrection baroCorrection "
            + "running_intakeTemperatureCoefficient running_coolantTemperatureCoefficient lua_fuelMult "
            + "isCranking acrActive fuelCutReason dfcoActive sparkCutReason luaIgnitionSkip luaSoftSparkSkip "
            + "luaHardSparkSkip tractionControlSparkSkip isLaunchCondition isFlatShiftConditionSatisfied "
            + "tpsAccelFuel isMapPredictionActive lua_fuelAdd m_knockFuelTrimMultiplier";
        StringBuilder log = new StringBuilder(header.replace(' ', '\t')).append("\nms");
        for (int i = 1; i < header.split(" ").length; i++) {
            log.append("\t-");
        }
        for (int i = 0; i <= 600; i++) {
            log.append('\n').append(i * 50).append((" 2000 50 15 85 14 0 50 50 78.3 1.08 15.876 1 0 0 0 "
                + "1 0 20 1 1 1 1 1 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0").replace(' ', '\t'));
        }
        Path input = temp.resolve("steady.msl");
        Files.write(input, log.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String[] args = args(input);
        byte[] before = Files.readAllBytes(Paths.get(args[1]));
        OfflineReplay.main(args);
        assertArrayEquals(before, Files.readAllBytes(Paths.get(args[1])));
        List<String> cells = report("cells");
        assertEquals(257, cells.size());
        List<String> samples = report("samples");
        assertEquals(602, samples.size());
        assertTrue(report("filters").stream().skip(1).allMatch(line -> line.endsWith(",601,0,0")));
        assertTrue(samples.get(1).contains(",DATA_GAP,"));
        assertTrue(samples.get(200).contains(",1.08,PASSED,"));
        assertEquals(1, cells.stream().filter(line -> line.contains(",UPDATED,")).count());
        String[] cell = cells.stream().filter(line -> line.startsWith("veTable,4,5,")).findFirst().get().split(",");
        assertEquals(78.3, Double.parseDouble(cell[5]), 1e-6);
        requirePositiveCorrection("veTable");
        assertEquals(84.6, Double.parseDouble(cell[6]), 1e-6);
        assertEquals(28.85, Double.parseDouble(cell[9]), 0.001);
        assertTrue(report("rejections").get(1).contains(",DATA_GAP,"));
        assertThrows(FileAlreadyExistsException.class, () -> OfflineReplay.main(args));
    }

    @Test
    void binaryFixtureIsFiltered() throws Exception, IniParsingException {
        OfflineReplay.main(args(resource("logview/test-log-binary-1.mlg")));
        assertEquals(199, report("samples").size());
        assertEquals(0.907, rejectedSeconds("veTable", "FILTERED"), 1e-6);
        assertEquals(256, report("cells").stream().filter(line -> line.contains(",NO_DATA,")).count());
    }

    private double rejectedSeconds(String table, String reason) throws Exception {
        String prefix = table + "," + reason + ",";
        return report("rejections").stream().filter(line -> line.startsWith(prefix))
            .mapToDouble(line -> Double.parseDouble(line.substring(prefix.length()))).findFirst().getAsDouble();
    }

    @Test
    void hd81RecordingWithSubstituteJanuaryTune() throws Exception, IniParsingException {
        String[] args = args(resource("logview/test-log-1.msl"));
        Path labels = temp.resolve("labels.properties");
        Files.write(labels, java.util.Arrays.asList("lambdaValue=Rear Lambda", "VBatt=Batt V",
            "afrGasolineScale=Rear Air/Fuel _Gas Scale", "tpsAccelFuel=Fuel: TPS acceleration add fuel m"));
        OfflineReplay.main(new String[]{args[0], args[1], args[2], args[3], labels.toString()});
        List<String> samples = report("samples");
        assertEquals(2697, samples.size());
        assertEquals(347, samples.stream().filter(line -> line.contains(",PASSED,")).count());
        assertEquals(0.937647, Double.parseDouble(samples.get(1).split(",")[3]), 1e-6);
        assertEquals(7.573, rejectedSeconds("veTable", "ECU_VE_MISMATCH"), 1e-6);
        assertEquals(1.995, rejectedSeconds("veTable", "TRANSIENT"), 1e-6);
        List<String> cells = report("cells");
        assertEquals(10, cells.stream().filter(line -> line.contains(",LOW_DATA,")).count());
        assertEquals(2, cells.stream().filter(line -> line.contains(",WITHIN_DEADBAND,")).count());
        assertFalse(cells.stream().anyMatch(line -> line.contains(",UPDATED,")));
    }

    /** A substitute simulator calibration pins the software output only. It was not the tune on this ride. */
    private void requirePositiveCorrection(String bank) throws Exception {
        assertTrue(report("samples").stream().anyMatch(row -> row.contains("," + bank + ",")
            && row.contains(",PASSED,")), bank + " has no accepted samples");
        assertTrue(report("cells").stream().skip(1).map(row -> row.split(",")).anyMatch(cell ->
            bank.equals(cell[0]) && "UPDATED".equals(cell[7]) && Double.parseDouble(cell[6]) > Double.parseDouble(cell[5])
                && Double.parseDouble(cell[9]) > 0 && Double.parseDouble(cell[13]) > 0),
            bank + " has no supported positive VE correction");
    }

    @Test
    @EnabledIfSystemProperty(named = "hd81Ride", matches = ".+")
    void warmHd81Ride() throws Exception, IniParsingException {
        Path capture = Paths.get(System.getProperty("hd81Ride"));
        Path tune = capture.resolve("tune.msq");
        Path log = capture.resolve("ride.mlg");
        byte[] before = Files.readAllBytes(tune);
        Path labels = capture.resolve("labels.properties");
        OfflineReplay.main(new String[]{capture.resolve("firmware.ini").toString(), tune.toString(),
            log.toString(), temp.resolve("report").toString(),
            (Files.exists(labels) ? labels : resource("hd81-binary-labels.properties")).toString()});
        assertArrayEquals(before, Files.readAllBytes(tune));
        for (String row : report("samples")) {
            assertFalse(row.contains(",UNITS_MISMATCH,") || row.contains(",ECU_VE_MISMATCH,"), row);
        }
        for (String bank : new String[]{"veTable", "ve2Table"}) {
            requirePositiveCorrection(bank);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "hd81Generated", matches = ".+")
    void twoBankHd81Replay() throws Exception, IniParsingException {
        Path board = Paths.get(System.getProperty("hd81Generated"));
        OfflineReplay.main(new String[]{board.resolve("tunerstudio/generated/rusefi_hd81.ini").toString(),
            board.resolve("simulator_tune_HARLEY_2021.msq").toString(), resource("logview/test-log-1.msl").toString(),
            temp.resolve("report").toString(), resource("hd81-labels.properties").toString()});
        List<String> samples = report("samples");
        assertEquals(5393, samples.size());
        List<String> cells = report("cells");
        assertEquals(2, cells.stream().filter(line -> line.contains(",UPDATED,")).count());
        for (String table : new String[]{"veTable", "ve2Table"}) {
            assertEquals(123, samples.stream().filter(line -> line.contains("," + table + ",")
                && line.contains(",PASSED,")).count());
            assertEquals(3.932, rejectedSeconds(table, "UNITS_MISMATCH"), 1e-6);
            assertEquals(2.718, rejectedSeconds(table, "ECU_VE_MISMATCH"), 1e-6);
            String[] cell = cells.stream().filter(line -> line.startsWith(table + ",0,17,")).findFirst().get().split(",");
            assertEquals("UPDATED", cell[7]);
            boolean rear = "veTable".equals(table);
            assertEquals(rear ? 56.4 : 56.9, Double.parseDouble(cell[5]), 1e-6);
            assertEquals(rear ? -23.936 : -25.835, Double.parseDouble(cell[13]), .001);
            assertEquals(123, Integer.parseInt(cell[8]));
            assertEquals(rear ? 42.9 : 42.2, Double.parseDouble(cell[6]), 1e-6);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "hd81Recordings", matches = ".+")
    void freeRevRecordingFailsCoolantGate() throws Exception, IniParsingException {
        coldRecording("free-rev.mlg", 4467, 3228, 237, 0);
    }

    @Test
    @EnabledIfSystemProperty(named = "hd81Recordings", matches = ".+")
    void julyRecordingFailsCoolantGateAndIncludesLowVoltage() throws Exception, IniParsingException {
        coldRecording("july-5/2026-07-05_10.49.15.mlg", 4711, 3561, 1142, 403);
    }

    private void coldRecording(String name, int rows, int filtered, int rpmRejected, int lowVoltage)
            throws Exception, IniParsingException {
        Path board = Paths.get(System.getProperty("hd81Generated"));
        Path tune = board.resolve("simulator_tune_HARLEY_2021.msq");
        byte[] before = Files.readAllBytes(tune);
        OfflineReplay.main(new String[]{board.resolve("tunerstudio/generated/rusefi_hd81.ini").toString(),
            tune.toString(), Paths.get(System.getProperty("hd81Recordings")).resolve(name).toString(),
            temp.resolve("report").toString(), resource("hd81-binary-labels.properties").toString()});
        assertArrayEquals(before, Files.readAllBytes(tune));
        List<String> filters = report("filters");
        assertEquals(6, filters.size());
        assertTrue(filters.contains("minCltFilter,coolant,<,60.0,0," + rows + ",0"));
        assertTrue(filters.contains("VBatt,VBatt,<,12.0," + (rows - lowVoltage) + "," + lowVoltage + ",0"));
        List<String> samples = report("samples");
        assertEquals(1 + 2 * (filtered + rpmRejected), samples.size());
        for (String bank : new String[]{"veTable", "ve2Table"}) {
            assertEquals(filtered, samples.stream().filter(line -> line.contains("," + bank + ",")
                && line.contains(",FILTERED,")).count());
            assertEquals(rpmRejected, samples.stream().filter(line -> line.contains("," + bank + ",")
                && line.contains(",RPM_RANGE,")).count());
        }
        List<String> cells = report("cells");
        assertEquals(769, cells.size());
        for (String line : cells.subList(1, cells.size())) {
            String[] cell = line.split(",");
            assertEquals("NO_DATA", cell[7], line);
            assertEquals(cell[5], cell[6], line);
        }
    }

    @Test
    void mismatchedTuneCannotProduceReport() throws Exception {
        String[] args = args(resource("logview/test-log-binary-1.mlg"));
        Path ini = temp.resolve("other.ini");
        String text = new String(Files.readAllBytes(Paths.get(args[0])), java.nio.charset.StandardCharsets.ISO_8859_1);
        Files.write(ini, text.replace("1043855279", "1043855280").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        args[0] = ini.toString();
        assertThrows(IllegalArgumentException.class, () -> OfflineReplay.main(args));
        assertFalse(Files.exists(temp.resolve("report")));
    }
}
