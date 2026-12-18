package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.util.RestorePointStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:tune_autosave] */
class AutosaveRecoveryTest {
    private static final String SIGNATURE = "rusEFI master.2026.11.20.uaefi.123";
    @TempDir
    Path root;

    private static IniFileModel ini() {
        String text = "[Constants]\n"
            + "signature = \"" + SIGNATURE + "\"\n"
            + "blockingFactor = 64\nnPages = 1\npageSize = 8\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "fuel = scalar, U08, 1, \"ms\", 1, 0, 0, 255, 0\n"
            + "spark = scalar, U08, 2, \"deg\", 1, 0, 0, 255, 0\n";
        try {
            RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            return IniFileReaderUtil.readIniFile(raw, "autosave-test.ini", new IniFileMetaInfoImpl(raw));
        } catch (Throwable e) {
            throw new AssertionError("test .ini", e);
        }
    }

    private static Map<Integer, ConfigurationImage> tune(int fuel, int spark) {
        return Map.of(0, ConfigurationImageTestHelper.newLittleEndian(new byte[]{0, (byte) fuel, (byte) spark, 0, 0, 0, 0, 0}));
    }

    @Test
    void offersTheChangesTheOpenTuneLacksUntilDismissed() throws Exception {
        IniFileModel ini = ini();
        RestorePointStore store = new RestorePointStore(root, 50, Clock.systemUTC());
        store.setSerialSourceForTests(OptionalLong::empty);
        AtomicReference<String> dismissed = new AtomicReference<>("");
        AutosaveRecovery recovery = new AutosaveRecovery(() -> store, dismissed::get, dismissed::set);

        assertEquals(Optional.empty(), recovery.find(tune(10, 5), ini), "no autosave");
        store.saveAutosave(MsqFactory.valueOf(tune(12, 7), ini));

        RestorePointStore.AutosaveOffer offer = recovery.find(tune(10, 5), ini).orElseThrow(AssertionError::new);
        assertEquals(2, offer.changedSettings);
        assertEquals(Optional.empty(), recovery.find(tune(12, 7), ini), "the open tune holds them");

        recovery.dismiss(offer.point);
        assertEquals(Optional.empty(), recovery.find(tune(10, 5), ini), "dismissed: not offered again");
        assertEquals(1, store.list(SIGNATURE, "").size(), "it stays in Restore Points");

        store.saveAutosave(MsqFactory.valueOf(tune(13, 7), ini));
        assertTrue(recovery.find(tune(10, 5), ini).isPresent(), "a newer autosave is offered");
    }

    @Test
    void noTuneOpenIsNoOffer() {
        AutosaveRecovery recovery = new AutosaveRecovery(() -> {
            throw new AssertionError("no tune: the store is not read");
        }, () -> "", value -> { });
        assertEquals(Optional.empty(), recovery.find(null, ini()));
        assertEquals(Optional.empty(), recovery.find(tune(1, 1), null));
    }

    @Test
    void theBannerSaysWhenForWhichCarAndHowMuch() throws Exception {
        RestorePointStore store = new RestorePointStore(root, 50, Clock.systemUTC());
        store.setSerialSourceForTests(OptionalLong::empty);
        IniFileModel ini = ini();
        store.saveAutosave(MsqFactory.valueOf(tune(12, 5), ini));
        RestorePointStore.AutosaveOffer offer = store.autosaveToOffer(MsqFactory.valueOf(tune(10, 5), ini))
            .orElseThrow(AssertionError::new);
        LocalDate day = offer.point.when.toLocalDate();
        assertTrue(AutosaveRecovery.title(offer, day).startsWith("Unsaved tune changes from today "),
            AutosaveRecovery.title(offer, day));
        assertTrue(AutosaveRecovery.title(offer, day).endsWith(" were kept"), "no Vehicle Name, no car");
        assertTrue(AutosaveRecovery.detail(offer).startsWith("1 setting differs from the tune open now."),
            AutosaveRecovery.detail(offer));

        LocalDate today = LocalDate.of(2026, 12, 18);
        assertEquals("today 14:32", AutosaveRecovery.when(LocalDateTime.of(2026, 12, 18, 14, 32, 5), today));
        assertEquals("yesterday 09:05", AutosaveRecovery.when(LocalDateTime.of(2026, 12, 17, 9, 5), today));
        assertEquals("3 Dec 18:40", AutosaveRecovery.when(LocalDateTime.of(2026, 12, 3, 18, 40), today));
    }
}
