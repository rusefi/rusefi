package com.rusefi.ui.widgets.tune;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.util.RestorePointStore;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.core.preferences.storage.PersistentConfiguration.getConfig;

/**
 * [tag:tune_autosave] Offers back the changes the car's autosave holds when the open tune lacks them: after the
 * console closed with changes not burned or saved, or the ECU's tune replaced them on a reconnect. An autosave the
 * user dismissed is not offered again; it stays in Restore Points.
 */
public final class AutosaveRecovery {
    private static final Logging log = getLogging(AutosaveRecovery.class);
    /** The console setting listing the autosaves dismissed, by file. */
    static final String DISMISSED_SETTING = "autosave_dismissed";
    private static final String SEPARATOR = "|";
    private static final int MAX_DISMISSED = 20;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final Supplier<RestorePointStore> store;
    private final Supplier<String> readDismissed;
    private final Consumer<String> writeDismissed;

    AutosaveRecovery(Supplier<RestorePointStore> store, Supplier<String> readDismissed, Consumer<String> writeDismissed) {
        this.store = store;
        this.readDismissed = readDismissed;
        this.writeDismissed = writeDismissed;
    }

    /** The console's: its restore points, dismissed autosaves kept in the console settings. */
    public static AutosaveRecovery shared() {
        return new AutosaveRecovery(RestorePointStore::shared,
            () -> getConfig().getRoot().getProperty(DISMISSED_SETTING, ""),
            value -> {
                getConfig().getRoot().setProperty(DISMISSED_SETTING, value);
                getConfig().save();
            });
    }

    /**
     * The autosave to offer for the open tune, its pages as the editor holds them; reads files, so not on the EDT.
     * Empty when there is none, it was dismissed, or the open tune already holds it.
     */
    public Optional<RestorePointStore.AutosaveOffer> find(Map<Integer, ConfigurationImage> openPages, IniFileModel ini) {
        if (openPages == null || openPages.get(0) == null || ini == null) {
            return Optional.empty();
        }
        try {
            Optional<RestorePointStore.AutosaveOffer> offer =
                store.get().autosaveToOffer(MsqFactory.valueOf(openPages, ini));
            return offer.filter(found -> !dismissed().contains(key(found.point)));
        } catch (IOException | RuntimeException e) {
            log.error("Failed to look for an autosave: " + e, e);
            return Optional.empty();
        }
    }

    /** Not offered again; the newest dismissals are remembered. */
    public void dismiss(RestorePointStore.RestorePoint point) {
        List<String> keys = dismissed();
        keys.remove(key(point));
        keys.add(key(point));
        while (keys.size() > MAX_DISMISSED) {
            keys.remove(0);
        }
        writeDismissed.accept(String.join(SEPARATOR, keys));
    }

    private List<String> dismissed() {
        String value = readDismissed.get();
        List<String> keys = new ArrayList<>();
        if (value != null) {
            Arrays.stream(value.split("\\" + SEPARATOR)).filter(key -> !key.isEmpty()).forEach(keys::add);
        }
        return keys;
    }

    private static String key(RestorePointStore.RestorePoint point) {
        return point.file.toAbsolutePath().normalize().toString();
    }

    /** "Unsaved tune changes from today 14:32 were kept for GT86 track car" */
    public static String title(RestorePointStore.AutosaveOffer offer, LocalDate today) {
        String car = offer.vehicleName.isEmpty() ? "" : " for " + offer.vehicleName;
        return "Unsaved tune changes from " + when(offer.point.when, today) + " were kept" + car;
    }

    /** What differs and what the buttons do. */
    public static String detail(RestorePointStore.AutosaveOffer offer) {
        int changed = offer.changedSettings;
        return String.format(Locale.ROOT, "%,d setting%s differ%s from the tune open now. "
                + "Restore Changes shows them first, so you choose what comes back.",
            changed, changed == 1 ? "" : "s", changed == 1 ? "s" : "");
    }

    static String when(LocalDateTime when, LocalDate today) {
        LocalDate day = when.toLocalDate();
        String prefix = day.equals(today) ? "today" : day.equals(today.minusDays(1)) ? "yesterday" : DAY.format(when);
        return prefix + " " + TIME.format(when);
    }
}
