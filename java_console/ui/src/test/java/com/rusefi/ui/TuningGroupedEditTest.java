package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:grouped_tune_edit] Edits of one group (a live VE Autotune session) are one undo step while that step is the
 * newest; an edit of another kind in between starts a new step.
 */
class TuningGroupedEditTest {
    @Test
    void editsOfOneGroupAreOneUndoStep() throws Throwable {
        IniFileModel ini = readIni();
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        Object group = new Object();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(ini);
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(new byte[]{10}), "page");

                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 11, group));
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 12, group));
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 13, group));
                assertEquals(13, value(tuning));

                button(tuning, "Undo").doClick();
                assertEquals(10, value(tuning), "one Undo takes back the whole group");
                assertFalse(button(tuning, "Undo").isEnabled());

                // After Undo the group's step is no longer the newest: the next edit is a step of its own.
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 20, group));
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 30, null));
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 40, group));
                button(tuning, "Undo").doClick();
                assertEquals(30, value(tuning), "an edit in between splits the group");
                button(tuning, "Undo").doClick();
                assertEquals(20, value(tuning));
                button(tuning, "Undo").doClick();
                assertEquals(10, value(tuning));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuningRef.get() != null) {
                    tuningRef.get().destroy();
                }
                context.getLinkManager().close();
            });
        }
    }

    @Test
    void aGroupEditAfterUndoLeavesNothingToRedo() throws Throwable {
        IniFileModel ini = readIni("value = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n"
            + "other = scalar, U08, 1, \"\", 1, 0, 0, 255, 0\n", 2, "field = \"Value\", value\nfield = \"Other\", other\n");
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        Object group = new Object();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(ini);
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(new byte[]{10, 50}), "page");

                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 11, group));
                // The user sets the other value in its field, then takes that back.
                List<JTextField> fields = new ArrayList<>();
                fields(tuning.getContent(), fields);
                JTextField other = fields.get(fields.size() - 1);
                other.setText("60");
                other.postActionEvent();
                assertEquals(60, value(tuning, 1));
                button(tuning, "Undo").doClick();
                assertEquals(11, value(tuning, 0));
                assertEquals(50, value(tuning, 1));
                assertTrue(button(tuning, "Redo").isEnabled());
                // The group's step is the newest again, so the next group edit joins it: a new edit like any other.
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 12, group));
                assertEquals(12, value(tuning, 0));
                assertFalse(button(tuning, "Redo").isEnabled(), "Redo would bring back a tune from before the edit");
                button(tuning, "Undo").doClick();
                assertEquals(10, value(tuning, 0), "the group is still one step");
                assertEquals(50, value(tuning, 1));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuningRef.get() != null) {
                    tuningRef.get().destroy();
                }
                context.getLinkManager().close();
            });
        }
    }

    @Test
    void aGroupEditIsTheNewestChangeForTheSharedUndoKeys() throws Throwable {
        IniFileModel ini = readIni();
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        Object group = new Object();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(ini);
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(new byte[]{10}), "page");

                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 11, group));
                // A gauge is moved in between, then the group edits again.
                long gaugeStamp = context.undoTimeline.edited();
                UndoTimeline.Source gauges = new UndoTimeline.Source() {
                    @Override
                    public long undoStamp() {
                        return gaugeStamp;
                    }

                    @Override
                    public long redoStamp() {
                        return UndoTimeline.NONE;
                    }

                    @Override
                    public String undo() {
                        return "gauge";
                    }

                    @Override
                    public String redo() {
                        return "gauge";
                    }
                };
                context.undoTimeline.register(gauges);
                assertTrue(tuning.applyEdit(image -> image.getContent()[0] = 12, group));
                UndoTimeline.Source next = context.undoTimeline.next(true);
                assertNotNull(next);
                assertNotSame(gauges, next, "the newest change is the group's VE edit");
                context.undoTimeline.unregister(gauges);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuningRef.get() != null) {
                    tuningRef.get().destroy();
                }
                context.getLinkManager().close();
            });
        }
    }

    private static void fields(Component root, List<JTextField> found) {
        if (root instanceof JTextField) {
            found.add((JTextField) root);
        }
        if (root instanceof Container) {
            for (Component child : ((Container) root).getComponents()) {
                fields(child, found);
            }
        }
    }

    private static int value(TuningPane tuning, int offset) {
        return tuning.getDialogForTests().getWorkingImage().getContent()[offset];
    }

    private static int value(TuningPane tuning) {
        ConfigurationImage image = tuning.getDialogForTests().getWorkingImage();
        return image.getContent()[0];
    }

    private static JButton button(TuningPane tuning, String text) {
        JButton found = find(tuning.getContent(), text);
        if (found == null) {
            throw new AssertionError("no " + text + " button");
        }
        return found;
    }

    private static JButton find(Component root, String text) {
        if (root instanceof JButton && text.equals(root.getAccessibleContext().getAccessibleName())) {
            return (JButton) root;
        }
        if (root instanceof Container) {
            for (Component child : ((Container) root).getComponents()) {
                JButton found = find(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static IniFileModel readIni() throws Throwable {
        return readIni("value = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n", 1, "field = \"Value\", value\n");
    }

    private static IniFileModel readIni(String constants, int pageSize, String fields) throws Throwable {
        String text = "[Constants]\n"
            + "signature = \"tuning-grouped-test\"\n"
            + "nPages = 1\npageSize = " + pageSize + "\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + constants
            + "[Menu]\nmenu = \"Setup\"\nsubMenu = page, \"Page\"\n"
            + "[UserDefined]\n"
            + "dialog = page, \"Page\"\n" + fields;
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "tuning-grouped-test.ini", new IniFileMetaInfoImpl(raw));
    }
}
