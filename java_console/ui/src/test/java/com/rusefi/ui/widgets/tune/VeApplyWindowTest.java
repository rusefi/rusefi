package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** The text of the window that asks before Apply. */
class VeApplyWindowTest {
    private static final boolean METRIC = true;

    @Test
    void windowSaysWhatEachTableGetsWhatHappensToTheTrimsAndWhatComesNext() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = new ArrayList<>();
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            tunes.get(0).sample(frame(METRIC, 2000, 50, 1.03, 1.0), true);
            tunes.get(0).sample(frame(METRIC, 3000, 50, 0.97, 1.0), true);
        }
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0.0), trims(0.01)},
            new boolean[]{true, true}, VeOldLimits.LIMITS);
        VeApplyWindow.Content content = VeApplyWindow.content(plan);
        assertEquals(Arrays.asList("Rear VE Table: 2 cells change, from -3.0 % to +3.0 %",
            "Front VE Table: no cell has enough data to change"), content.tableLines);
        assertEquals(VeApplyWindow.TRIMS + ".", content.trims);
        assertEquals(Arrays.asList("Only 2 cells change. The cells around them keep their values, so check the table "
            + "for steps."), content.warnings);
        assertEquals("The new VE goes to the ECU now, not burned. Ride to check it, then press Burn to ECU in Tuning to keep it. After the "
            + "Burn the ECU is asked to save the cleared trims; with an SD card it saves them once USB is unplugged with "
            + "the ignition on. Press Burn to ECU before switching the ignition off: the ECU may save the cleared trims by itself, "
            + "and then the old VE would run without them.", content.next);
        String html = VeApplyWindow.html(content, true);
        assertTrue(html.contains("This cannot be undone with Undo."), html);
        assertTrue(html.contains("Rear VE Table: 2 cells change"), html);

        VeApplyPlan none = new VeApplyPlan(image, tunes, null, new boolean[]{false, true}, VeOldLimits.LIMITS);
        VeApplyWindow.Content nothing = VeApplyWindow.content(none);
        assertEquals("Rear VE Table: not changed by this ride", nothing.tableLines.get(0));
        assertNull(nothing.trims);
        assertEquals(Arrays.asList("The ride data changes no cell."), nothing.warnings);
        assertEquals("The new VE goes to the ECU now, not burned. Ride to check it, then press Burn to ECU in Tuning to keep it.",
            nothing.next);
    }
}
