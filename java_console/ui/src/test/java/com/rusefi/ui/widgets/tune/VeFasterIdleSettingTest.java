package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_idle_average_hold] The former setting "Add fuel sooner at an unsteady idle (test)" is gone: below the
 * high-load rows the averaged point's hold counts for every session, and in the high-load rows it never does. The
 * settings show no such box, and a value stored by an older console changes nothing: Start leaves the averaged hold's
 * writer off in every table, the Start window says writes are a second apart, and Details has no line on it.
 */
class VeFasterIdleSettingTest {
    private static final boolean METRIC = true;
    /** The stored key and the box's text of the former setting. */
    private static final String KEY = "faster_idle_fuel";
    private static final String TEXT = "Add fuel sooner at an unsteady idle";

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static Node setting(String stored) {
        Node settings = new Node();
        if (stored != null) {
            settings.setProperty(KEY, stored);
        }
        return settings;
    }

    /** Presses Start and checks that live tuning writes. */
    private static void start(VeAutotuneLivePaneTest.Rig rig) {
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    private static void texts(Component component, List<String> into) {
        if (component instanceof AbstractButton) {
            into.add(((AbstractButton) component).getText());
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                texts(child, into);
            }
        }
    }

    @Test
    void theSettingsShowNoSuchBoxAndAStoredValueChangesNothing() throws Exception, IniParsingException {
        for (boolean detector : new boolean[]{false, true}) {
            IniFileModel ini = detector ? VeAutotuneTestModel.tuningDetectorIni() : VeAutotuneTestModel.ini();
            for (String stored : new String[]{null, "true", "false"}) {
                ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
                SwingUtilities.invokeAndWait(() -> {
                    Node settings = setting(stored);
                    VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null, settings);
                    List<String> buttons = new ArrayList<>();
                    texts(rig.pane.settingsSection, buttons);
                    String what = "stored " + stored + ", tuning detector ini " + detector + ": " + buttons;
                    assertTrue(buttons.contains(VeSettingsSection.WAIT_FOR_WARM_TEXT), what);
                    for (String text : buttons) {
                        assertFalse(text != null && text.contains(TEXT), what);
                    }
                    assertFalse(rig.pane.detailsText().contains(TEXT), rig.pane.detailsText());
                    start(rig);
                    assertFalse(rig.pane.writer.session.tunes.isEmpty());
                    for (VeAutotune tune : rig.pane.writer.session.tunes) {
                        assertFalse(tune.averageHold, tune.ve.title + ", " + what);
                    }
                    assertTrue(rig.windowText.startsWith(VeLiveWindow.WRITES_SECOND_APART), rig.windowText);
                    assertFalse(rig.windowText.contains(TEXT), rig.windowText);
                    assertFalse(rig.pane.detailsText().contains(TEXT), rig.pane.detailsText());
                    // The stored value is left as it was: Start reads no such setting and writes none.
                    assertEquals(stored, settings.getProperty(KEY, null), what);
                });
            }
        }
    }
}
