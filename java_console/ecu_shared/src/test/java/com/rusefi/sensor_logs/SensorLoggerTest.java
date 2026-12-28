package com.rusefi.sensor_logs;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SensorLoggerTest {
    @TempDir
    Path tempDir;

    @Test
    void datalogLabelInBinaryHeader() throws Exception {
        String text = "[MegaTune]\nsignature = test\n[Constants]\npageSize = 0\n"
                + "pageReadCommand = R\nochBlockSize = 2\n"
                + "[OutputChannels]\nRPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
                + "[Datalog]\nentry = RPMValue, \"RPM\", int, \"%d\"\n";
        Path iniPath = tempDir.resolve("logging.ini");
        Files.writeString(iniPath, text);
        IniFileModel ini = IniFileReaderUtil.readIniFile(iniPath.toString());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        BinarySensorLog<CustomBinaryLogEntry> log = new BinarySensorLog<>(
                entry -> entry.getValue(new byte[]{0, (byte) 0xd2, 4}),
                SensorLogger.getOutputChannels(ini), output);
        log.writeSensorLogLineChecked();
        log.close();
        ByteBuffer data = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.BIG_ENDIAN);
        assertEquals(2, data.getShort(22));
        assertEquals("Time", readFieldName(data, 0));
        assertEquals("RPM", readFieldName(data, 1));
        assertEquals(1234, data.getShort(data.getInt(16) + ROW_HEADER));
    }

    /** [tag:image_byte_order] output channel bytes are in the byte order declared by the controller's ini */
    @Test
    void bigEndianOutputChannel() throws Exception {
        String text = "[MegaTune]\nsignature = test\n[Constants]\nendianness = big\npageSize = 0\n"
                + "pageReadCommand = R\nochBlockSize = 2\n"
                + "[OutputChannels]\nRPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
                + "[Datalog]\nentry = RPMValue, \"RPM\", int, \"%d\"\n";
        Path iniPath = tempDir.resolve("bigEndian.ini");
        Files.writeString(iniPath, text);
        IniFileModel ini = IniFileReaderUtil.readIniFile(iniPath.toString());
        assertEquals(ByteOrder.BIG_ENDIAN, ini.getByteOrder());
        CustomBinaryLogEntry rpm = SensorLogger.getOutputChannels(ini).get(0);
        assertEquals(1234, rpm.getValue(new byte[]{0, 4, (byte) 0xd2}));
    }

    @Test
    void datalogOrderKeepsLabelsAttachedToValuesAndUnlistedChannels() throws Exception {
        String text = "[MegaTune]\nsignature = test\n[Constants]\npageSize = 0\n"
                + "pageReadCommand = R\nochBlockSize = 6\n"
                + "[OutputChannels]\nMAPValue = scalar, U16, 0, \"kPa\", 0.1, 0\n"
                + "coolant = scalar, S16, 2, \"deg C\", 0.01, 0\n"
                + "isCltError = bits, U08, 4, [2:2]\n"
                + "rawClt = scalar, U08, 5, \"V\", 0.1, 0\n"
                + "computed = { coolant * 2 }\n"
                + "[Datalog]\nentry = time, \"Time\", float, \"%.3f\"\n"
                + "entry = COOLANT, \"CLT\", float, \"%.2f\"\n"
                + "entry = isCltError, \"Error: CLT\", int, \"%d\"\n"
                + "entry = computed, \"Computed\", float, \"%.2f\"\n"
                + "entry = mapvalue, \"MAP\", float, \"%.1f\"\n";
        Path iniPath = tempDir.resolve("ordered.ini");
        Files.writeString(iniPath, text);
        IniFileModel ini = IniFileReaderUtil.readIniFile(iniPath.toString());
        byte[] response = {0, (byte) 0xe8, 3, (byte) 0x85, (byte) 0xff, 4, 25};
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        BinarySensorLog<CustomBinaryLogEntry> log = new BinarySensorLog<>(
                entry -> entry.getValue(response), SensorLogger.getOutputChannels(ini), output);
        log.writeSensorLogLineChecked();
        log.close();
        ByteBuffer data = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.BIG_ENDIAN);
        assertEquals(5, data.getShort(22), "No duplicate MAP alias or unsupported computed channels");
        assertEquals("Time", readFieldName(data, 0), "the writer's own, not the .ini's host-only channel");
        assertEquals("CLT", readFieldName(data, 1));
        assertEquals("Error: CLT", readFieldName(data, 2));
        assertEquals("MAP", readFieldName(data, 3));
        assertEquals("rawClt", readFieldName(data, 4), "Unlisted channels retain their original case");
        assertEquals(0.01f, data.getFloat(24 + 89 + 46));
        assertEquals(0.1f, data.getFloat(24 + 3 * 89 + 46));
        data.position(data.getInt(16) + ROW_HEADER);
        assertEquals(-123, data.getShort());
        assertEquals(1, data.get());
        assertEquals(1000, data.getShort());
        assertEquals(25, data.get());
        assertEquals(1, data.remaining());
    }

    @Test
    void startsAndStopsExplicitly() throws Exception {
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        IniFileModel ini = mock(IniFileModel.class);
        ScalarIniField rpm = new ScalarIniField("rpm", 0, "RPM", FieldType.UINT16, 1, "0", 0);
        ScalarIniField notGauge = new ScalarIniField("notGauge", 2, "V", FieldType.UINT8, 0.1, "1", 0);
        EnumIniField flag = new EnumIniField("flag", 3, FieldType.UINT8,
                new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 1, 0);
        ScalarIniField map = new ScalarIniField("MAPValue", 4, "kPa", FieldType.UINT16, 0.1, "1", 0);
        Map<String, IniField> outputChannels = new LinkedHashMap<>();
        outputChannels.put("rpm", rpm);
        outputChannels.put("notGauge", notGauge);
        outputChannels.put("flag", flag);
        outputChannels.put("MAPValue", map);

        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(ini.getAllOutputChannels()).thenReturn(outputChannels);
        when(ini.getGauges()).thenReturn(Collections.emptyMap());
        when(ini.getOutputChannel("rpm")).thenReturn(rpm);
        when(ini.getOutputChannel("notGauge")).thenReturn(notGauge);
        when(ini.getOutputChannel("flag")).thenReturn(flag);
        when(ini.getOutputChannel("MAPValue")).thenReturn(map);

        SensorLogger logger = new SensorLogger(() -> protocol);
        Path file = tempDir.resolve("selected.mlg");
        byte[] tune = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><msq><note>\u03bb tune</note></msq>\n"
                .getBytes(StandardCharsets.UTF_8);
        assertFalse(logger.isLogging());
        try {
            assertTrue(logger.start(file.toFile(), tune));
            assertTrue(logger.isLogging());
            assertTrue(logger.isLoggingEveryChannel());
            assertTrue(logger.start(file.toFile()));
            SensorCentral sensorCentral = SensorCentral.getInstance();
            long generation = sensorCentral.getOutputChannelDemand().getGeneration();
            assertTrue(sensorCentral.getOutputChannelDemand().isFull());

            byte[] response = {0, 42, 0, 7, 2, -46, 4};
            BitSet valid = new BitSet(response.length - 1);
            valid.set(0, response.length - 1);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                response, valid, Collections.emptySet(), generation - 1, true), ini, null);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                response, valid, Collections.singleton("rpm"), generation, false), ini, null);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                response, valid, Collections.emptySet(), generation, true), ini, null);
        } finally {
            logger.stop();
        }
        assertFalse(logger.isLogging());
        assertFalse(SensorCentral.getInstance().getOutputChannelDemand().isFull());
        assertTrue(Files.exists(file));
        assertArrayEquals(tune, MlgTune.read(file));

        ByteBuffer data = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.BIG_ENDIAN);
        assertEquals(6, data.getShort(22));
        assertEquals("Time", readFieldName(data, 0));
        assertEquals("MAP", readFieldName(data, 5));
        data.position(data.getInt(16) + ROW_HEADER);
        assertEquals(42, data.getShort());
        assertEquals(7, data.get());
        assertEquals(1, data.get());
        assertEquals(1234, data.getShort());
        assertEquals(1234, data.getShort());
        assertEquals(1, data.remaining(), "One checksum byte should follow the only log row");
        data.get();
        assertFalse(data.hasRemaining(), "Only the generation-matched full snapshot should be logged");
    }

    /** The duration a log viewer reads from the rows, known at stop without reading the file. */
    @Test
    void recordingDurationRunsFromTheFirstToTheLastRow() throws Exception {
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        IniFileModel ini = mock(IniFileModel.class);
        ScalarIniField rpm = new ScalarIniField("rpm", 0, "RPM", FieldType.UINT16, 1, "0", 0);
        Map<String, IniField> outputChannels = new LinkedHashMap<>();
        outputChannels.put("rpm", rpm);
        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(ini.getAllOutputChannels()).thenReturn(outputChannels);
        when(ini.getGauges()).thenReturn(Collections.emptyMap());
        when(ini.getOutputChannel("rpm")).thenReturn(rpm);

        AtomicLong now = new AtomicLong(1000);
        SensorLogger logger = new SensorLogger(() -> protocol, now::get);
        assertTrue(Double.isNaN(logger.getLastRecordingSeconds()), "nothing recorded yet");
        try {
            assertTrue(logger.start(tempDir.resolve("timed.mlg").toFile()));
            SensorCentral sensorCentral = SensorCentral.getInstance();
            long generation = sensorCentral.getOutputChannelDemand().getGeneration();
            byte[] response = {0, 0, 3, -24};
            BitSet valid = new BitSet(response.length - 1);
            valid.set(0, response.length - 1);
            for (long time : new long[]{1000, 1100, 3350}) {
                now.set(time);
                sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                        response, valid, Collections.emptySet(), generation, true), ini, null);
            }
            assertTrue(Double.isNaN(logger.getLastRecordingSeconds()), "known once the recording stops");
        } finally {
            logger.stop();
        }
        assertEquals(2.35, logger.getLastRecordingSeconds(), 1e-9);
    }

    /** Partial snapshots must cover all recorded fields and belong to this recording. */
    @Test
    void profileRecordsOnlyItsSignals() throws Exception {
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        IniFileModel ini = mock(IniFileModel.class);
        ScalarIniField rpm = new ScalarIniField("RPMValue", 0, "RPM", FieldType.UINT16, 1, "0", 0);
        ScalarIniField clt = new ScalarIniField("coolant", 2, "C", FieldType.INT16, 1, "0", 0);
        ScalarIniField map = new ScalarIniField("MAPValue", 4, "kPa", FieldType.UINT16, 1, "0", 0);
        Map<String, IniField> outputChannels = new LinkedHashMap<>();
        outputChannels.put("RPMValue", rpm);
        outputChannels.put("coolant", clt);
        outputChannels.put("MAPValue", map);
        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(ini.getAllOutputChannels()).thenReturn(outputChannels);

        LoggingProfile profile = new LoggingProfiles(new com.rusefi.core.preferences.storage.Node(), null).create("Short");
        profile.add("coolant");
        SensorLogger logger = new SensorLogger(() -> protocol);
        Path file = tempDir.resolve("profile.mlg");
        SensorCentral sensorCentral = SensorCentral.getInstance();
        // SensorCentral is shared by the whole test JVM: other subscribers, such as ConnectionStatusLogic, stay registered.
        Set<String> otherDemand = new HashSet<>(sensorCentral.getOutputChannelDemand().getChannels());
        Set<String> recordingDemand = new HashSet<>(otherDemand);
        recordingDemand.add("rpmvalue");
        recordingDemand.add("coolant");
        try {
            assertTrue(logger.start(file.toFile(), null, profile));
            assertFalse(logger.isLoggingEveryChannel());
            long generation = sensorCentral.getOutputChannelDemand().getGeneration();
            assertFalse(sensorCentral.getOutputChannelDemand().isFull());
            assertEquals(recordingDemand, sensorCentral.getOutputChannelDemand().getChannels());
            byte[] response = {0, -24, 3, 85, 0, 100, 0};
            BitSet valid = new BitSet(response.length - 1);
            valid.set(0, 3);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                    response, valid, Collections.emptySet(), generation, false), ini, null);
            valid.set(3);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                    response, valid, Collections.emptySet(), generation - 1, false), ini, null);
            sensorCentral.grabSensorValues(new OutputChannelSnapshot(
                    response, valid, Collections.emptySet(), generation, false), ini, null);
        } finally {
            logger.stop();
        }
        assertEquals(otherDemand, sensorCentral.getOutputChannelDemand().getChannels());

        ByteBuffer data = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.BIG_ENDIAN);
        assertEquals(3, data.getShort(22));
        assertEquals("Time", readFieldName(data, 0), "in every profile");
        assertEquals("RPMValue", readFieldName(data, 1));
        assertEquals("coolant", readFieldName(data, 2));
        data.position(data.getInt(16) + ROW_HEADER);
        assertEquals(1000, data.getShort());
        assertEquals(85, data.getShort());
        assertEquals(1, data.remaining(), "only the checksum follows");
    }

    /** [tag:mlg_time_field] block type, counter and timestamp, then the float Time every row starts with */
    private static final int ROW_HEADER = 4 + 4;

    private static String readFieldName(ByteBuffer data, int index) {
        byte[] name = new byte[34];
        data.position(24 + index * 89 + 1);
        data.get(name);
        return new String(name, StandardCharsets.US_ASCII).trim();
    }
}
