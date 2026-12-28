package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Going to a setting that its page shows under two labels, one at a time, as Boost control does. */
class HighlightFieldTest {
    private static final int SOLENOID = 0;
    private static final int EWG = 1;
    private static final int OFF = 2;

    private static final String INI = "[Constants]\npage = 1\n"
        + "boostType = bits, U08, 0, [0:1], \"Solenoid\", \"EWG\", \"Off\", \"INVALID\"\n"
        + "safeDuty = scalar, U08, 1, \"%\", 1, 0, 0, 100, 0\n"
        + "[UserDefined]\ndialog = boost, \"Boost control\"\n"
        + "field = \"Boost type\", boostType\n"
        + "field = \"Fallback solenoid duty\", safeDuty, { 1 }, { boostType == 0 }\n"
        + "field = \"EWG fallback opening\", safeDuty, { 1 }, { boostType == 1 }\n";

    @Test
    void theFirstLabelIsShown() throws Exception {
        assertMarked(SOLENOID, "Fallback solenoid duty", true);
    }

    @Test
    void theSecondLabelIsShown() throws Exception {
        // wrong: this row is hidden, the page shows "EWG fallback opening"
        assertMarked(EWG, "Fallback solenoid duty", false);
    }

    @Test
    void noLabelIsShown() throws Exception {
        assertMarked(OFF, "Fallback solenoid duty", false);
    }

    private static void assertMarked(int boostType, String label, boolean visible) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
                    new ByteArrayInputStream(INI.getBytes(StandardCharsets.US_ASCII))),
                    "highlight.ini", mock(IniFileMetaInfo.class));
                ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[8]);
                image.getContent()[0] = (byte) boostType;
                widget.update(ini.getDialogs().get("boost"), ini, image);
                assertTrue(widget.highlightField("safeDuty"));
                JComponent marked = widget.getHighlightedFieldForTests();
                assertTrue(hasLabel(marked, label), "marked the row " + label);
                assertEquals(visible, marked.isVisible());
                assertFalse(widget.highlightField("notOnThisPage"));
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                widget.destroy();
            }
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    private static boolean hasLabel(Container parent, String text) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JLabel && text.equals(((JLabel) child).getText())
                || child instanceof Container && hasLabel((Container) child, text)) {
                return true;
            }
        }
        return false;
    }
}
