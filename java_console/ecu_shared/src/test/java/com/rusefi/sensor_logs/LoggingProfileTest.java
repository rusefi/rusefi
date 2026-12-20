package com.rusefi.sensor_logs;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.tune.xml.Msq;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggingProfileTest {
    private static final String INI = "[MegaTune]\nsignature = test\n[Constants]\npageSize = 0\n"
            + "pageReadCommand = R\nochBlockSize = 16\n"
            + "[OutputChannels]\n"
            + "RPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
            + "totalTriggerErrorCounter = scalar, U16, 2, \"count\", 1, 0\n"
            + "currentIdlePosition = scalar, U16, 4, \"%\", 1, 0\n"
            + "MAPValue = scalar, U16, 6, \"kPa\", 0.1, 0\n"
            + "coolant = scalar, S16, 8, \"deg C\", 0.01, 0\n"
            + "VBatt = scalar, U16, 10, \"V\", 0.001, 0\n"
            + "boostDuty = scalar, U16, 12, \"%\", 0.01, 0\n"
            + "idleTarget = scalar, U16, 14, \"RPM\", 1, 0\n"
            + "[GaugeConfigurations]\n"
            + "gaugeCategory = Trigger\n"
            + "triggerErrorsGauge = totalTriggerErrorCounter, \"Trigger error count\", \"count\", 0, 100, 0, 0, 10, 50, 0, 0\n"
            + "gaugeCategory = Idle\n"
            + "idlePositionGauge = currentIdlePosition, \"Idle position\", \"%\", 0, 100, 0, 0, 100, 100, 1, 1\n"
            + "[Datalog]\n"
            + "entry = RPMValue, \"RPM\", int, \"%d\"\n"
            + "entry = totalTriggerErrorCounter, \"Trigger Error Counter\", int, \"%d\"\n"
            + "entry = currentIdlePosition, \"Idle: Position\", float, \"%.3f\"\n"
            + "entry = MAPValue, \"MAP\", float, \"%.1f\"\n"
            + "entry = coolant, \"CLT\", float, \"%.2f\"\n"
            + "entry = VBatt, \"VBatt\", float, \"%.3f\"\n"
            + "entry = boostDuty, \"Boost: duty\", float, \"%.2f\"\n"
            + "entry = idleTarget, \"Idle: Target RPM\", int, \"%d\"\n";

    @TempDir
    Path tempDir;
    private IniFileModel ini;

    @BeforeEach
    void readIni() throws Exception {
        Path path = tempDir.resolve("profiles.ini");
        Files.writeString(path, INI);
        ini = IniFileReaderUtil.readIniFile(path.toString());
    }

    private static List<String> labels(List<CustomBinaryLogEntry> entries) {
        List<String> labels = new ArrayList<>();
        for (CustomBinaryLogEntry entry : entries) {
            labels.add(entry.getName());
        }
        return labels;
    }

    private List<String> recorded(LoggingProfile profile) {
        return labels(profile.select(SensorLogger.getOutputChannels(ini), ini));
    }

    @Test
    void sdProfileUsesGeneratedBitsAndPreservesOtherTuneSettings() throws Exception {
        assertFalse(SdLoggingProfile.supported(ini));
        Path file = tempDir.resolve("sd.ini");
        Files.writeString(file, INI.replace("pageSize = 0", "pageSize = 12")
                .replace("[OutputChannels]", "page = 1\n"
                        + "sdLoggingFieldMask = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
                        + "sdLoggingSchemaId = scalar, U32, 4, \"\", 1, 0, 0, 2147483647, 0\n"
                        + "useCustomSdLoggingProfile = bits, U08, 8, [4:4], \"Full\", \"Selected fields\"\n"
                        + "[OutputChannels]\n#define sdLogChannels0=\"RPMValue\", \"idleTarget\", \"coolant\", "
                        + "\"VBatt\", \"currentIdlePosition\", \"totalTriggerErrorCounter\", \"boostDuty\", "
                        + "\"reserved\", \"MAPValue\""));
        ini = IniFileReaderUtil.readIniFile(file.toString());
        assertTrue(SdLoggingProfile.supported(ini));
        ConfigurationImage image = new ConfigurationImage(12, ini.getByteOrder());
        image.getContent()[8] = 4;
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        LoggingProfile profile = profiles.create("Short");
        profile.add("mapvalue");
        profile.add("missing");
        SdLoggingProfile sd = new SdLoggingProfile(ini, profile);
        sd.apply(image);
        assertEquals(1, image.getContent()[0]);
        assertEquals(1, image.getContent()[1]);
        assertEquals(20, image.getContent()[8]);
        assertTrue(sd.estimate().contains("13 bytes"));
        assertTrue(sd.estimate().contains("missing"));
        assertEquals(1999661653, image.getByteBuffer(4, 4).getInt());
        assertEquals(sd.schemaId(), sd.storedSchemaId(image));
        assertTrue(sd.isEnabled(image));
        assertEquals(List.of("RPMValue", "MAPValue"), sd.selectedChannels(image));
        assertEquals(List.of("missing"), sd.unavailableChannels());
        ConfigurationImage incompatible = image.clone();
        incompatible.getByteBuffer(4, 4).putInt(123);
        assertTrue(sd.selectedChannels(incompatible).isEmpty());
        ConfigurationImage restored = Msq.valueOf(image, image.getSize(), "test", ini).asImage(ini);
        assertEquals(1, restored.getContent()[1]);
        assertEquals(image.getByteBuffer(4, 4).getInt(), restored.getByteBuffer(4, 4).getInt());
        assertEquals(16, restored.getContent()[8] & 16);
        new SdLoggingProfile(ini, profiles.get(LoggingProfile.FULL_ID)).apply(image);
        assertEquals(4, image.getContent()[8]);
        assertEquals(0, image.getContent()[0]);
        assertEquals(0, image.getByteBuffer(4, 4).getInt());
    }

    @Test
    void recommendedSetsComeFromTheIniCategoryPlusContextInLogOrder() {
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        assertEquals(Arrays.asList("RPM", "Trigger Error Counter", "MAP", "VBatt"),
                recorded(profiles.get(LoggingProfile.TRIGGER_ID)));
        assertEquals(Arrays.asList("RPM", "Idle: Position", "MAP", "CLT", "VBatt", "Idle: Target RPM"),
                recorded(profiles.get(LoggingProfile.IDLE_ID)));
        assertEquals(SensorLogger.getOutputChannels(ini).size(),
                recorded(profiles.get(LoggingProfile.FULL_ID)).size(), "Full records everything");
    }

    @Test
    void editsToARecommendedProfileAreKeptAsChanges() {
        LoggingProfile trigger = new LoggingProfiles(new Node(), null).get(LoggingProfile.TRIGGER_ID);
        assertFalse(trigger.isEdited());

        trigger.remove("VBatt", ini);
        trigger.add("boostDuty");
        trigger.remove("rpmvalue", ini);
        assertTrue(trigger.isEdited());
        assertEquals("Recommended, edited", trigger.describe());
        assertEquals(Arrays.asList("VBatt"), new ArrayList<>(trigger.getRemoved()));
        assertEquals(Arrays.asList("boostDuty"), new ArrayList<>(trigger.getAdded()));
        assertEquals(Arrays.asList("RPM", "Trigger Error Counter", "MAP", "Boost: duty"), recorded(trigger),
                "RPM is locked");

        trigger.add("VBATT");
        assertTrue(trigger.getRemoved().isEmpty(), "adding a removed signal back restores it");
        trigger.reset();
        assertFalse(trigger.isEdited());
        assertEquals(Arrays.asList("RPM", "Trigger Error Counter", "MAP", "VBatt"), recorded(trigger));
    }

    @Test
    void fullCannotBeEditedAndCustomStartsEmpty() {
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        LoggingProfile full = profiles.get(LoggingProfile.FULL_ID);
        full.remove("MAPValue", ini);
        assertEquals(8, recorded(full).size());

        LoggingProfile custom = profiles.create("Boost run");
        assertEquals(Arrays.asList("RPM"), recorded(custom), "only the locked signals");
        custom.add("boostDuty");
        custom.add("MAPValue");
        custom.remove("MAPValue", ini);
        assertTrue(custom.getRemoved().isEmpty(), "custom profiles have nothing recommended to remember");
        assertEquals(Arrays.asList("RPM", "Boost: duty"), recorded(custom));
    }

    @Test
    void duplicatingFullStartsFromEverything() {
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        LoggingProfile copy = profiles.duplicate(profiles.get(LoggingProfile.FULL_ID), "Almost all", ini);
        assertEquals(LoggingProfile.Kind.CUSTOM, copy.getKind());
        copy.remove("coolant", ini);
        assertEquals(7, recorded(copy).size());
    }

    @Test
    void channelsTheIniLacksAreSkipped() {
        LoggingProfile custom = new LoggingProfiles(new Node(), null).create("Old ECU");
        custom.add("noSuchChannel");
        assertEquals(Arrays.asList("RPM"), recorded(custom));
    }

    @Test
    void profilesAndTheChoiceSurviveARestart() {
        Node node = new Node();
        LoggingProfiles profiles = new LoggingProfiles(node, tempDir.toFile());
        assertSame(profiles.get(LoggingProfile.FULL_ID), profiles.selected(), "Full until chosen otherwise");
        LoggingProfile trigger = profiles.get(LoggingProfile.TRIGGER_ID);
        trigger.remove("VBatt", ini);
        trigger.add("boostDuty");
        LoggingProfile custom = profiles.create("Boost run");
        custom.add("MAPValue");
        profiles.select(custom.getId());

        LoggingProfiles restarted = new LoggingProfiles(node, tempDir.toFile());
        assertEquals("Boost run", restarted.selected().getName());
        assertEquals(Arrays.asList("RPM", "MAP"), recorded(restarted.selected()));
        assertEquals(Arrays.asList("RPM", "Trigger Error Counter", "MAP", "Boost: duty"),
                recorded(restarted.get(LoggingProfile.TRIGGER_ID)));
    }

    @Test
    void deletingTheChosenProfileFallsBackToFull() {
        Node node = new Node();
        LoggingProfiles profiles = new LoggingProfiles(node, tempDir.toFile());
        LoggingProfile custom = profiles.create("Short");
        profiles.select(custom.getId());
        profiles.delete(LoggingProfile.TRIGGER_ID);
        assertEquals(4, profiles.list().size(), "built-in profiles can't be deleted");

        profiles.delete(custom.getId());
        assertEquals(LoggingProfile.FULL_ID, profiles.selected().getId());
        LoggingProfiles restarted = new LoggingProfiles(node, tempDir.toFile());
        assertNull(restarted.get(custom.getId()));
        assertEquals(3, restarted.list().size());
    }

    @Test
    void ownProfilesAreOneFileEachNamedAfterTheProfile() throws Exception {
        Path folder = tempDir.resolve("logging_profiles");
        LoggingProfiles profiles = new LoggingProfiles(new Node(), folder.toFile());
        LoggingProfile custom = profiles.create("Boost run");
        custom.add("MAPValue");
        custom.add("boostDuty");
        profiles.save();

        Path file = folder.resolve("Boost run.txt");
        assertEquals(Arrays.asList("# rusEFI logging profile: one .ini output channel per line", "boostDuty", "MAPValue"),
                Files.readAllLines(file));
        assertFalse(Files.exists(tempDir.resolve(LoggingProfile.TRIGGER_ID + ".txt")), "built-in profiles stay in the config");

        profiles.rename(custom, "boost Run 2");
        assertFalse(Files.exists(file), "renaming moves the file");
        assertTrue(Files.exists(folder.resolve("boost Run 2.txt")));

        profiles.delete(custom.getId());
        assertFalse(Files.exists(folder.resolve("boost Run 2.txt")), "deleting removes the file");
    }

    @Test
    void aSharedFileDroppedIntoTheFolderIsAProfile() throws Exception {
        Path folder = Files.createDirectories(tempDir.resolve("logging_profiles"));
        Files.write(folder.resolve("From a friend.txt"), Arrays.asList("# shared", "", "  MAPValue ", "coolant"));
        Files.write(folder.resolve("notes.md"), Arrays.asList("MAPValue"));

        LoggingProfiles profiles = new LoggingProfiles(new Node(), folder.toFile());
        assertEquals(4, profiles.list().size(), "only .txt files are profiles");
        LoggingProfile shared = profiles.list().get(3);
        assertEquals("From a friend", shared.getName());
        assertEquals(Arrays.asList("RPM", "MAP", "CLT"), recorded(shared));
    }

    @Test
    void profilesKeptInTheConfigByOlderConsolesMoveToFiles() throws Exception {
        Node node = new Node();
        node.setProperty(LoggingProfiles.CUSTOM, "custom1,custom2");
        node.setProperty(LoggingProfiles.SELECTED, "custom2");
        node.getChild("custom1").setProperty(LoggingProfiles.NAME, "Idle tune");
        node.getChild("custom1").setProperty(LoggingProfiles.ADDED, "coolant");
        node.getChild("custom2").setProperty(LoggingProfiles.NAME, "Boost/MAP");
        node.getChild("custom2").setProperty(LoggingProfiles.ADDED, "MAPValue,boostDuty");
        Path folder = tempDir.resolve("logging_profiles");

        LoggingProfiles profiles = new LoggingProfiles(node, folder.toFile());
        assertEquals("Boost_MAP", profiles.selected().getName(), "a name a file can't hold is cleaned up");
        assertEquals(Arrays.asList("RPM", "MAP", "Boost: duty"), recorded(profiles.selected()));
        assertTrue(Files.exists(folder.resolve("Idle tune.txt")));
        assertTrue(Files.exists(folder.resolve("Boost_MAP.txt")));
        assertNull(node.getConfig().get(LoggingProfiles.CUSTOM));
        assertNull(node.getConfig().get("custom1"));

        LoggingProfiles restarted = new LoggingProfiles(node, folder.toFile());
        assertEquals(5, restarted.list().size(), "moved once, not again");
        assertEquals("Boost_MAP", restarted.selected().getName());
    }

    @Test
    void namesMustWorkAsFileNames() {
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        assertTrue(profiles.problem("a/b").contains("can't contain"));
        assertTrue(profiles.problem("what?").contains("can't contain"));
        assertTrue(profiles.problem(".hidden").contains("dot"));
        assertTrue(profiles.problem("trigger").contains("already"));
        assertNull(profiles.problem("Track day 2"));
    }
}
