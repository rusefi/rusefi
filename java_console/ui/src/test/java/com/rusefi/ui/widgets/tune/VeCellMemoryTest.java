package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** [tag:ve_cell_marks] The touched marks kept between sessions: storage, validation cell by cell and every drop rule. */
class VeCellMemoryTest {
    private static final double[] X = {1000, 2000, 3000, 4000, 5000};
    private static final double[] Y = {30, 50, 70, 90};
    private static final String FIELD = "veTable";
    private static final String ECU = "a1b2c3d4e5f60718";
    private static final long T0 = 1_766_300_000_000L;

    private static VeCellMemory memory(Node settings) {
        VeCellMemory memory = new VeCellMemory(settings);
        memory.use(ECU, FIELD, X, Y, T0);
        return memory;
    }

    /** Cell 1/1 written to 52.5, cell 2/3 to 50.0 two minutes later. */
    private static VeCellMemory marked(Node settings) {
        VeCellMemory memory = memory(settings);
        memory.wrote(FIELD, 1, 1, 52.5, T0);
        memory.wrote(FIELD, 2, 3, 50.0, T0 + 120_000);
        return memory;
    }

    @Test
    void marksSurviveASaveAndALoadIntoANewMemory() {
        Node settings = new Node();
        VeCellMemory before = marked(settings);
        assertTrue(before.dirty());
        assertTrue(before.save(T0 + 120_000, true));
        assertFalse(before.dirty());

        VeCellMemory after = memory(settings);
        VeCellMemory.Mark touched = after.at(FIELD, 1, 1, 52.5);
        assertNotNull(touched);
        assertEquals(52.5, touched.value, 1e-9);
        assertEquals(T0, touched.writtenAt);
        VeCellMemory.Mark other = after.at(FIELD, 2, 3, 50.0);
        assertNotNull(other);
        assertEquals(T0 + 120_000, other.writtenAt);
        assertNull(after.at(FIELD, 0, 0, 50.0));
    }

    @Test
    void aMarkHoldsOnlyWhileTheCellsVeEqualsTheStoredValue() {
        VeCellMemory memory = marked(new Node());
        assertNull(memory.at(FIELD, 1, 1, 52.6), "another value shows no mark");
        memory.check(FIELD, 1, 1, 52.5, T0);
        assertNotNull(memory.at(FIELD, 1, 1, 52.5), "the same value keeps it");
        // An edit in Tuning, another tune, Undo, Restore or a power cycle back to the burned VE: another value.
        memory.check(FIELD, 1, 1, 50.0, T0);
        assertNull(memory.at(FIELD, 1, 1, 52.5), "the mark is dropped, not hidden");
        assertNull(memory.at(FIELD, 1, 1, 50.0));
        memory.check(FIELD, 2, 3, 50.1, T0);
        assertNull(memory.at(FIELD, 2, 3, 50.0));
    }

    @Test
    void theToolsNextWriteKeepsTheCellTouchedWithTheNewValueAndTime() {
        VeCellMemory memory = marked(new Node());
        memory.wrote(FIELD, 2, 3, 48.0, T0 + 200_000);
        VeCellMemory.Mark mark = memory.at(FIELD, 2, 3, 48.0);
        assertNotNull(mark);
        assertEquals(T0 + 200_000, mark.writtenAt);
        assertNull(memory.at(FIELD, 2, 3, 50.0));
    }

    @Test
    void anApplyThatLandsIsTheToolsWriteAndOneThatDoesNotLeavesNothing() {
        VeCellMemory memory = marked(new Node());
        memory.expect(FIELD, 0, 2, 47.0);
        memory.check(FIELD, 0, 2, 50.0, T0);
        assertNull(memory.at(FIELD, 0, 2, 50.0), "not landed yet");
        memory.check(FIELD, 0, 2, 47.0, T0 + 1000);
        VeCellMemory.Mark mark = memory.at(FIELD, 0, 2, 47.0);
        assertNotNull(mark);
        assertEquals(T0 + 1000, mark.writtenAt);

        memory.expect(FIELD, 0, 4, 47.0);
        memory.dropExpected();
        memory.check(FIELD, 0, 4, 47.0, T0 + 2000);
        assertNull(memory.at(FIELD, 0, 4, 47.0), "an Apply that failed is no write of the tool");
    }

    @Test
    void otherAxesOrSizeDropTheTablesMarks() {
        Node settings = new Node();
        marked(settings).save(T0, true);
        VeCellMemory other = new VeCellMemory(settings);
        other.use(ECU, FIELD, new double[]{1000, 2000, 3000, 4000, 5500}, Y, T0);
        assertNull(other.at(FIELD, 1, 1, 52.5));
        assertTrue(other.dirty(), "what was stored goes at the next save");
        other.save(T0, true);
        VeCellMemory back = memory(settings);
        assertNull(back.at(FIELD, 1, 1, 52.5), "the old axes' marks are gone");
        VeCellMemory bigger = new VeCellMemory(settings);
        bigger.use(ECU, FIELD, X, new double[]{30, 50, 70, 90, 100}, T0);
        assertNull(bigger.at(FIELD, 1, 1, 52.5));
    }

    @Test
    void clearMarksTakesTheSelectedCellsOrAll() {
        VeCellMemory memory = marked(new Node());
        assertEquals(1, memory.clear(FIELD, Collections.singletonList(new int[]{1, 1})));
        assertNull(memory.at(FIELD, 1, 1, 52.5));
        assertNotNull(memory.at(FIELD, 2, 3, 50.0));
        memory.wrote(FIELD, 0, 0, 51.0, T0);
        assertEquals(2, memory.clear(FIELD, null));
        assertNull(memory.at(FIELD, 2, 3, 50.0));
        assertEquals(0, memory.clear(FIELD, null));
    }

    @Test
    void theSettingsAreWrittenAtMostEveryFifteenSecondsAndOnlyWhenAMarkWasAddedOrDropped() {
        VeCellMemory memory = marked(new Node());
        assertTrue(memory.save(T0, false));
        memory.check(FIELD, 1, 1, 52.5, T0 + 20_000);
        assertFalse(memory.dirty(), "the same value: nothing changed");
        assertFalse(memory.save(T0 + 20_000, false), "nothing changed");
        memory.wrote(FIELD, 0, 0, 51.0, T0 + 1000);
        assertFalse(memory.save(T0 + 14_999, false), "within 15 s of the last save");
        assertTrue(memory.save(T0 + 15_000, false));
        memory.check(FIELD, 0, 0, 50.0, T0 + 15_100);
        assertTrue(memory.dirty(), "dropped");
        assertFalse(memory.save(T0 + 15_100, false));
        assertTrue(memory.save(T0 + 15_100, true), "Stop, Clear marks, another ECU and close save at once");
    }

    @Test
    void twoEcusWithTheSameBaseTuneKeepSeparateMarks() {
        Node settings = new Node();
        VeCellMemory memory = new VeCellMemory(settings);
        memory.use("1111111111111111", FIELD, X, Y, T0);
        memory.wrote(FIELD, 2, 3, 50.0, T0);
        memory.wrote(FIELD, 1, 1, 52.5, T0);
        memory.save(T0, true);
        // The other bike, same base tune: none of the first one's marks, also not on its unwritten cell of 50.0.
        memory.use("2222222222222222", FIELD, X, Y, T0 + 10);
        assertNull(memory.at(FIELD, 2, 3, 50.0));
        memory.wrote(FIELD, 0, 0, 50.0, T0 + 10);
        memory.save(T0 + 10, true);
        VeCellMemory first = new VeCellMemory(settings);
        first.use("1111111111111111", FIELD, X, Y, T0 + 20);
        assertNotNull(first.at(FIELD, 2, 3, 50.0));
        assertNotNull(first.at(FIELD, 1, 1, 52.5));
        assertNull(first.at(FIELD, 0, 0, 50.0));
        VeCellMemory second = new VeCellMemory(settings);
        second.use("2222222222222222", FIELD, X, Y, T0 + 20);
        assertNotNull(second.at(FIELD, 0, 0, 50.0));
        assertNull(second.at(FIELD, 2, 3, 50.0));
    }

    @Test
    void atMostTwentyEcusAreKeptTheLeastRecentlyUsedGoesFirst() {
        Node settings = new Node();
        for (int i = 0; i <= VeCellMemory.MAX_ECUS; i++) {
            VeCellMemory memory = new VeCellMemory(settings);
            memory.use(String.format("%016d", i), FIELD, X, Y, T0 + i);
            memory.wrote(FIELD, 0, 0, 51.0, T0 + i);
            memory.save(T0 + i, true);
            if (i == 5) {
                // ECU 0 comes back: used now, so not the oldest any more.
                VeCellMemory again = new VeCellMemory(settings);
                again.use(String.format("%016d", 0), FIELD, X, Y, T0 + 100);
                again.wrote(FIELD, 0, 1, 51.0, T0 + 100);
                again.save(T0 + 100, true);
            }
        }
        Node marks = settings.getChild(VeCellMemory.NODE);
        assertEquals(VeCellMemory.MAX_ECUS, marks.getConfig().size(), marks.getConfig().keySet().toString());
        assertFalse(marks.getConfig().containsKey(VeCellMemory.key(String.format("%016d", 1), FIELD)),
            "ECU 1 was used least recently");
        assertTrue(marks.getConfig().containsKey(VeCellMemory.key(String.format("%016d", 0), FIELD)));
        assertTrue(marks.getConfig().containsKey(VeCellMemory.key(String.format("%016d", 20), FIELD)));
    }

    @Test
    void aCorruptOrOlderStoredSetIsIgnoredNeverAnException() {
        String[][] broken = {
            {"version", "0"},
            // The format that also held Done is not read: build 11 was never released.
            {"version", "1"},
            {"cells", "not base64!"},
            {"cells", "AAAA"},
            {"rpm_bins", "x,y"},
            {"load_bins", ""},
        };
        for (String[] damage : broken) {
            Node settings = new Node();
            marked(settings).save(T0, true);
            Node child = settings.getChild(VeCellMemory.NODE).getChild(VeCellMemory.key(ECU, FIELD));
            child.setProperty(damage[0], damage[1]);
            VeCellMemory memory = assertDoesNotThrow(() -> memory(settings), Arrays.toString(damage));
            assertNull(memory.at(FIELD, 1, 1, 52.5), Arrays.toString(damage));
            memory.wrote(FIELD, 0, 0, 51.0, T0);
            assertTrue(memory.save(T0, true));
            assertNotNull(memory(settings).at(FIELD, 0, 0, 51.0), "a new set replaces it");
        }
        // A cell that says it is outside the table, and something that is no set at all.
        Node settings = new Node();
        VeCellMemory memory = marked(settings);
        memory.save(T0, true);
        Node child = settings.getChild(VeCellMemory.NODE).getChild(VeCellMemory.key(ECU, FIELD));
        byte[] raw = java.util.Base64.getDecoder().decode(child.getProperty("cells"));
        raw[0] = 9;
        child.setProperty("cells", java.util.Base64.getEncoder().encodeToString(raw));
        settings.getChild(VeCellMemory.NODE).getConfig().put("junk", "text");
        assertNull(assertDoesNotThrow(() -> memory(settings)).at(FIELD, 1, 1, 52.5));
        VeCellMemory fresh = memory(settings);
        fresh.wrote(FIELD, 0, 0, 51.0, T0);
        assertDoesNotThrow(() -> fresh.save(T0, true));
    }

    @Test
    void aStoredSetHoldsNoValueThatNamesTheEcu() throws IniParsingException {
        IniFileModel ini = identityIni();
        ConfigurationImage image = new ConfigurationImage(new byte[64], ByteOrder.LITTLE_ENDIAN);
        assertEquals(VeCellMemory.SHARED, VeCellMemory.identity(ini, image), "neither: the shared set");
        assertEquals(VeCellMemory.SHARED, VeCellMemory.identity(null, image));

        byte[] vin = "1HD1KHM10KB654321".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(vin, 0, image.getContent(), 20, vin.length);
        String byVin = VeCellMemory.identity(ini, image);
        assertTrue(byVin.matches("[0-9a-f]{16}"), byVin);

        image.getContent()[0] = 0x12;
        image.getContent()[11] = 0x34;
        String byUid = VeCellMemory.identity(ini, image);
        assertTrue(byUid.matches("[0-9a-f]{16}"), byUid);
        assertNotEquals(byVin, byUid, "the MCU id comes first");
        image.getContent()[11] = 0x35;
        assertNotEquals(byUid, VeCellMemory.identity(ini, image), "another MCU id, another ECU");

        Node settings = new Node();
        VeCellMemory memory = new VeCellMemory(settings);
        memory.use(byUid, FIELD, X, Y, T0);
        memory.wrote(FIELD, 1, 1, 52.5, T0);
        memory.save(T0, true);
        Node marks = settings.getChild(VeCellMemory.NODE);
        StringBuilder stored = new StringBuilder(marks.getConfig().keySet().toString());
        for (Object child : marks.getConfig().values()) {
            stored.append(((Node) child).getConfig());
        }
        assertFalse(stored.toString().contains("1HD1") || stored.toString().contains("654321"), stored.toString());
        assertTrue(stored.toString().contains(byUid), "only the hash names it");
    }

    /** The size of a full set: two tables of 16 x 24 cells, every cell touched. */
    @Test
    void aFullSetOfTwoLargeTablesStaysSmall() {
        double[] x = new double[24];
        double[] y = new double[16];
        for (int i = 0; i < x.length; i++) {
            x[i] = 800 + 300 * i;
        }
        for (int i = 0; i < y.length; i++) {
            y[i] = 20 + 6 * i;
        }
        Node settings = new Node();
        VeCellMemory memory = new VeCellMemory(settings);
        for (String field : new String[]{"veTable", "ve2Table"}) {
            memory.use(ECU, field, x, y, T0);
            for (int row = 0; row < y.length; row++) {
                for (int col = 0; col < x.length; col++) {
                    memory.wrote(field, row, col, 60 + 0.1 * col, T0);
                }
            }
        }
        memory.save(T0 + 1000, true);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.beans.XMLEncoder encoder = new java.beans.XMLEncoder(out)) {
            encoder.writeObject(settings.getConfig());
        }
        System.out.println("cell marks, 2 x 384 cells: " + out.size() + " bytes of XML");
        assertTrue(out.size() < 20_000, out.size() + " bytes");
    }

    private static IniFileModel identityIni() throws IniParsingException {
        String text = "signature = \"marks\"\n"
            + "[Constants]\npage = 1\n"
            + "device_uid1 = scalar, U32, 0, \"\", 1, 0, 0, 100, 0\n"
            + "device_uid2 = scalar, U32, 4, \"\", 1, 0, 0, 100, 0\n"
            + "device_uid3 = scalar, U32, 8, \"\", 1, 0, 0, 100, 0\n"
            + "vinNumber = string, ASCII, 20, 17, 17\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getSignature()).thenReturn("marks");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }
}
