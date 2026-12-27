package com.rusefi.ui.widgets.tune;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.ui.basic.LoadTuneHelper;
import com.rusefi.util.RestorePointStore;
import org.jetbrains.annotations.Nullable;

import javax.swing.SwingUtilities;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** [tag:restore_points] Keeps the tune live tuning starts from as a restore point. Never waits, never throws. */
final class VeStartCopy {
    private static final Logging log = Logging.getLogging(VeStartCopy.class);
    /** The note of the restore point. */
    static final String NOTE = "Before VE Autotune";
    /** The message after a save that failed. */
    static final String FAILED = "The copy of the tune from the last Start may not have been saved.";
    /** The sentence that tells the tuner about the copy. */
    static final String START_LINE =
        "Start keeps a copy of the tune. Find it under File > " + LoadTuneHelper.RESTORE_POINTS_TEXT + " in the menu.";

    /** Writes the pages (0 is the main page) as a tune; runs off the EDT. */
    interface Saver {
        void save(Map<Integer, ConfigurationImage> pages, IniFileModel ini) throws Exception;
    }

    private final Saver saver;
    private final Executor fileWork;
    private final Executor answers;

    VeStartCopy(RestorePointStore store) {
        this(into(store), work -> fileThread(work).start(), SwingUtilities::invokeLater);
    }

    /**
     * @param fileWork runs the write
     * @param answers runs the answer on the EDT
     */
    VeStartCopy(Saver saver, Executor fileWork, Executor answers) {
        this.saver = saver;
        this.fileWork = fileWork;
        this.answers = answers;
    }

    /**
     * The saver of the console: a manual point named {@link #NOTE}, also when the newest point holds the same tune
     * (a "Before burn" one after a session, say), so that every Start has a point with this name.
     */
    static Saver into(RestorePointStore store) {
        return (pages, ini) -> store.saveAlways(MsqFactory.valueOf(pages, ini), RestorePointStore.Reason.MANUAL, NOTE);
    }

    /**
     * A new thread that is not a daemon, so it does not die with the thread that made it. Closing the console still ends
     * the process: a copy that is being written at that moment can be missing or cut off.
     */
    static Thread fileThread(Runnable work) {
        Thread thread = new Thread(work, "restore-point");
        thread.setDaemon(false);
        return thread;
    }

    /**
     * On the EDT. Clones the pages now, so that no later edit is in the copy, and writes them on another thread.
     * Nothing thrown gets out; it is logged and answered as false.
     *
     * @param secondary the secondary tune pages by their id
     * @param saved hears true or false once, on the EDT
     */
    void keep(@Nullable ConfigurationImage main, Map<Integer, ConfigurationImage> secondary,
              @Nullable IniFileModel ini, Consumer<Boolean> saved) {
        try {
            Objects.requireNonNull(main, "no tune");
            Objects.requireNonNull(ini, "no INI");
            Map<Integer, ConfigurationImage> pages = new HashMap<>();
            secondary.forEach((page, image) -> pages.put(page, image.clone()));
            pages.put(0, main.clone());
            fileWork.execute(() -> write(pages, ini, saved));
        } catch (Throwable e) {
            log.error("The copy of the tune at Start was not started", e);
            answers.execute(() -> saved.accept(false));
        }
    }

    private void write(Map<Integer, ConfigurationImage> pages, IniFileModel ini, Consumer<Boolean> saved) {
        boolean done = false;
        try {
            saver.save(pages, ini);
            done = true;
        } catch (Throwable e) {
            log.error("The copy of the tune at Start was not saved", e);
        }
        boolean answer = done;
        answers.execute(() -> saved.accept(answer));
    }
}
