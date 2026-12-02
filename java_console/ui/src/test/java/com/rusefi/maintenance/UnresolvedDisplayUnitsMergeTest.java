package com.rusefi.maintenance;

import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.Msq;
import com.rusefi.tune.xml.PcVariable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static java.util.Collections.emptySet;
import static org.junit.jupiter.api.Assertions.*;

class UnresolvedDisplayUnitsMergeTest {
    @TempDir Path dir;
    private Msq tune;
    private IniFileModel sourceIni;
    private CalibrationsInfo destination;
    private final TestCallbacks callbacks = new TestCallbacks();

    @BeforeEach
    void setUp() throws Exception {
        String fields = "pageSize = 3\npageReadCommand = \"R\"\nochBlockSize = 0\n"
            + "[PcVariables]\nmetric = scalar, U08, \"\", 1, 0, 0, 1, 0\n"
            + "metricPressure = scalar, U08, \"\", 1, 0, 0, 1, 0\n"
            + "[Constants]\npage = 1\n"
            + "fanBins = array, S08, 0, [2], {metric ? \"C\" : \"F\"},"
            + " {metric ? 1 : 1.8}, {metric ? 0 : 17.77777}, -40, 127, 0\n"
            + "pressure = scalar, U08, 2, {metricPressure ? \"kPa\" : \"psi\"},"
            + " {metricPressure ? 1 : 0.145038}, 0, 0, 255, 0\n";
        Path definition = dir.resolve("source.ini");
        Files.writeString(definition, "signature = \"source\"\n" + fields);
        sourceIni = IniFileReaderUtil.readIniFile(definition.toString());
        Path targetFile = dir.resolve("target.ini");
        Files.writeString(targetFile, "signature = \"target\"\n" + fields);
        IniFileModel targetIni = IniFileReaderUtil.readIniFile(targetFile.toString());
        destination = new CalibrationsInfo(targetIni,
            new ConfigurationImageWithMeta(null, new byte[]{10, 20, 90}, targetIni.getByteOrder()));

        // #10741: fanBins can be converted before pressure fails because its selector is absent.
        tune = Msq.create(3, "source");
        tune.bibliography.setTuneComment("Partial imperial tune");
        PcVariable metric = new PcVariable();
        metric.setName("metric");
        metric.setValue("0");
        tune.page.get(0).pcVariable.add(metric);
        tune.findPage().constant.add(new Constant("fanBins", "F", "140 100", "0", "2", "1"));
        tune.findPage().constant.add(new Constant("pressure", "psi", "14.5", "1"));
        tune.writeXmlFile(dir.resolve("before.msq").toString());
    }

    @Test
    void strictMergeRejectsTheTuneAndIdentifiesTheMissingSelector() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> CalibrationsHelper.mergeCalibrations(sourceIni, tune, destination, callbacks, emptySet()));
        assertTrue(error.getMessage().contains("pressure"), error.getMessage());
        assertTrue(error.getCause().getMessage().contains("cannot resolve display expression {metricPressure"),
            error.getCause().getMessage());
    }

    @Test
    void partialMergeKeepsDestinationPressureAndImportsTheTemperatureBins() {
        CalibrationsHelper.MergeResult result = CalibrationsHelper.mergeCalibrationsWithPartialFailure(
            sourceIni, tune, destination, callbacks, emptySet());
        assertEquals(List.of("pressure"), result.failedFields);
        assertTrue(callbacks.getContent().contains("Skipped pressure: cannot resolve display expression {metricPressure"));
        CalibrationsInfo merged = result.mergedCalibrations.orElseThrow();
        assertArrayEquals(new byte[]{60, 38, 90}, merged.getImage().getConfigurationImage().getContent());
    }

    @AfterEach
    void sourceTuneAndDestinationBaselineAreUnchanged() throws Exception {
        tune.writeXmlFile(dir.resolve("after.msq").toString());
        assertEquals(Files.readString(dir.resolve("before.msq")), Files.readString(dir.resolve("after.msq")));
        assertArrayEquals(new byte[]{10, 20, 90}, destination.getImage().getConfigurationImage().getContent());
    }
}
