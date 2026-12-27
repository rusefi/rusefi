package com.rusefi.autotune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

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
        assertTrue(samples.get(1).contains(",DATA_GAP,"));
        assertTrue(samples.get(200).contains(",1.08,PASSED,"));
        assertEquals(1, cells.stream().filter(line -> line.contains(",UPDATED,")).count());
        String[] cell = cells.stream().filter(line -> line.startsWith("veTable,4,5,")).findFirst().get().split(",");
        assertEquals(78.3, Double.parseDouble(cell[5]), 1e-6);
        assertEquals(84.6, Double.parseDouble(cell[6]), 1e-6);
        assertEquals(28.85, Double.parseDouble(cell[9]), 0.001);
        assertTrue(report("rejections").get(1).contains(",DATA_GAP,"));
        assertThrows(FileAlreadyExistsException.class, () -> OfflineReplay.main(args));
    }

    @Test
    void binaryFixtureIsFiltered() throws Exception, IniParsingException {
        OfflineReplay.main(args(resource("logview/test-log-binary-1.mlg")));
        assertTrue(report("rejections").stream().anyMatch(line -> line.contains(",FILTERED,")));
        assertFalse(report("cells").stream().anyMatch(line -> line.contains(",UPDATED,")));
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
