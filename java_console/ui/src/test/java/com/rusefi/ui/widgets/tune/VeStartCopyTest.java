package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.util.RestorePointStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import static com.rusefi.ui.widgets.tune.RestorePointsWindowTest.SIGNATURE;
import static com.rusefi.ui.widgets.tune.RestorePointsWindowTest.ini;
import static com.rusefi.ui.widgets.tune.RestorePointsWindowTest.olderTune;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:restore_points] The copy of the tune at every Start: what is saved, on which thread, and what is answered. */
class VeStartCopyTest {
    /** The id of a secondary tune page. */
    private static final int SECONDARY = 0x100;

    @TempDir
    Path dir;
    private final List<Boolean> answers = new ArrayList<>();

    private RestorePointStore store(Path root) {
        RestorePointStore store = new RestorePointStore(root, RestorePointStore.DEFAULT_KEEP, Clock.systemDefaultZone());
        store.setSerialSourceForTests(OptionalLong::empty);
        return store;
    }

    /** Everything runs at once, on the thread that asks. */
    private static VeStartCopy atOnce(VeStartCopy.Saver saver) {
        return new VeStartCopy(saver, Runnable::run, Runnable::run);
    }

    @Test
    void theCopyIsAManualPointNamedBeforeVeAutotune() throws Exception {
        RestorePointStore store = store(dir);
        IniFileModel ini = ini();
        atOnce(VeStartCopy.into(store)).keep(olderTune(), Collections.emptyMap(), ini, answers::add);

        List<RestorePointStore.RestorePoint> points = store.list(SIGNATURE, "");
        assertEquals(1, points.size());
        RestorePointStore.RestorePoint point = points.get(0);
        assertEquals(RestorePointStore.Reason.MANUAL, point.reason);
        assertEquals("Before VE Autotune", point.readNote());
        assertEquals(0, RestorePointDiff.of(point.readTune(), olderTune(), ini).changedValues);
        // The comparison above can tell: the open tune of the other tests differs from this one.
        assertEquals(3, RestorePointDiff.of(point.readTune(), RestorePointsWindowTest.openTune(), ini).changedValues);
        assertEquals(Collections.singletonList(true), answers);
    }

    /** After a session the newest "Before burn" point can already hold the same tune under another name. */
    @Test
    void aTuneThatIsAlreadyTheNewestPointIsKeptAgain() throws Exception {
        RestorePointStore store = store(dir);
        IniFileModel ini = ini();
        store.save(MsqFactory.valueOf(Collections.singletonMap(0, olderTune()), ini),
            RestorePointStore.Reason.BEFORE_BURN, null);
        VeStartCopy copy = atOnce(VeStartCopy.into(store));
        copy.keep(olderTune(), Collections.emptyMap(), ini, answers::add);
        copy.keep(olderTune(), Collections.emptyMap(), ini, answers::add);

        List<RestorePointStore.RestorePoint> points = store.list(SIGNATURE, "");
        assertEquals(3, points.size());
        assertEquals(RestorePointStore.Reason.MANUAL, points.get(0).reason);
        assertEquals(RestorePointStore.Reason.MANUAL, points.get(1).reason);
        assertEquals(RestorePointStore.Reason.BEFORE_BURN, points.get(2).reason);
    }

    /** The pages are taken on the thread that asks; a change after that is not in the copy. */
    @Test
    void theCopyHoldsThePagesAsTheyWereWhenAsked() throws Exception {
        List<Runnable> held = new ArrayList<>();
        List<Map<Integer, ConfigurationImage>> saves = new ArrayList<>();
        VeStartCopy copy = new VeStartCopy((pages, ini) -> saves.add(pages), held::add, Runnable::run);
        ConfigurationImage main = olderTune();
        ConfigurationImage second = RestorePointsWindowTest.openTune();
        byte[] mainThen = main.getContent().clone();
        byte[] secondThen = second.getContent().clone();
        copy.keep(main, Collections.singletonMap(SECONDARY, second), ini(), answers::add);
        main.getContent()[8]++;
        second.getContent()[8]++;

        assertEquals(1, held.size());
        assertTrue(saves.isEmpty(), "nothing is written on the thread that asks");
        assertTrue(answers.isEmpty());
        held.get(0).run();
        assertEquals(1, saves.size());
        Map<Integer, ConfigurationImage> pages = saves.get(0);
        assertEquals(new HashSet<>(Arrays.asList(0, SECONDARY)), pages.keySet());
        assertArrayEquals(mainThen, pages.get(0).getContent());
        assertArrayEquals(secondThen, pages.get(SECONDARY).getContent());
        assertEquals(Collections.singletonList(true), answers);
    }

    /** A normal end of the console lets a running write finish, whatever thread pressed Start. */
    @Test
    void theFileThreadIsNoDaemon() throws Exception {
        AtomicReference<Thread> made = new AtomicReference<>();
        Thread maker = new Thread(() -> made.set(VeStartCopy.fileThread(() -> {
        })));
        maker.setDaemon(true);
        maker.start();
        maker.join();
        assertFalse(made.get().isDaemon());
        assertEquals("restore-point", made.get().getName());
    }

    private void failsQuietly(VeStartCopy copy, ConfigurationImage main, IniFileModel ini) {
        answers.clear();
        assertDoesNotThrow(() -> copy.keep(main, Collections.emptyMap(), ini, answers::add));
        assertEquals(Collections.singletonList(false), answers);
    }

    @Test
    void aSaverThatThrowsAnswersFailed() {
        failsQuietly(atOnce((pages, ini) -> {
            throw new IOException("no space");
        }), olderTune(), ini());
        failsQuietly(atOnce((pages, ini) -> {
            throw new NoClassDefFoundError("no writer");
        }), olderTune(), ini());
    }

    /** No thread can be started, say: it goes wrong where Start runs. */
    @Test
    void fileWorkThatThrowsOnTheEventThreadAnswersFailed() {
        failsQuietly(new VeStartCopy((pages, ini) -> fail("not reached"), work -> {
            throw new RejectedExecutionException("no thread");
        }, Runnable::run), olderTune(), ini());
    }

    @Test
    void aFolderThatCannotBeWrittenAnswersFailed() throws Exception {
        Path file = Files.createFile(dir.resolve("a file"));
        failsQuietly(atOnce(VeStartCopy.into(store(file))), olderTune(), ini());
    }

    @Test
    void noTuneOrNoIniAnswersFailed() throws Exception {
        RestorePointStore store = store(dir);
        List<Map<Integer, ConfigurationImage>> saves = new ArrayList<>();
        failsQuietly(atOnce((pages, ini) -> saves.add(pages)), null, ini());
        failsQuietly(atOnce((pages, ini) -> saves.add(pages)), olderTune(), null);
        failsQuietly(atOnce(VeStartCopy.into(store)), olderTune(), null);
        assertTrue(saves.isEmpty(), "nothing is written without a tune or its INI");
        assertTrue(store.list(SIGNATURE, "").isEmpty());
    }

    @Test
    void theWords() {
        assertEquals("Start keeps a copy of the tune. Find it under File > Restore Points\u2026 in the menu.",
            VeStartCopy.START_LINE);
        assertEquals("The copy of the tune from the last Start may not have been saved.", VeStartCopy.FAILED);
        assertEquals("Before VE Autotune", VeStartCopy.NOTE);
    }
}
