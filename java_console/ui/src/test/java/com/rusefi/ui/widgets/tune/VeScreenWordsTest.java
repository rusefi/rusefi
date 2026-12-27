package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Words on screen that say what was judged and what comes, and none that only a programmer reads. */
class VeScreenWordsTest {
    private static final int REAR = 0;
    private static final int LIGHT_ROW = 1;
    private static final int HIGH_ROW = 3;
    private static final int COL = 2;

    /** The rear table with one cell held on its breakpoints at this need (a factor), and the owner's band in %. */
    private static VeTableCells.Source done(int row, double need, double band) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(true),
            ini.getVeAnalyzeMaps().get(0)));
        VeLimits limits = VeOldLimits.LIMITS.withDoneWithin(band);
        tune.setLimits(limits);
        VeAutotuneTestModel.feed(tune, VeAutotuneTestModel.frame(true, VeAutotuneTestModel.RPM_BINS[COL],
            VeAutotuneTestModel.LOAD_BINS_KPA[row], need, 1.0), VeAutotuneTestModel.FULL_FRAMES);
        VeTableCells.Source source = VeTestCells.of(limits, tune).source();
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, source.proposal(REAR, row, COL).status);
        assertEquals("Done - move on", VeCockpit.cellStatus(source, REAR, row, COL).text);
        return source;
    }

    private static String line(VeTableCells.Source source, int row, VeTableCells.View view) {
        return VeCockpit.detail(source, REAR, row, COL, view);
    }

    /** "Done - move on" beside a live reading that is off: the line says the average it judges, and the band. */
    @Test
    void aDoneCellSaysTheAverageItJudgesAndItsBand() throws IniParsingException {
        assertEquals("Average 4.4 % rich · band ± 5 %", line(done(LIGHT_ROW, 0.956, 5), LIGHT_ROW,
            VeTableCells.View.VE));
        assertEquals("Average 2.0 % lean · band ± 5 %", line(done(LIGHT_ROW, 1.02, 5), LIGHT_ROW,
            VeTableCells.View.CHANGE));
        assertEquals("Average on target · band ± 5 %", line(done(LIGHT_ROW, 1.0, 5), LIGHT_ROW,
            VeTableCells.View.VE));
        // At high load a lean cell is done only within the narrow band: that one is named.
        assertEquals("Average 0.3 % lean · band ± 0.5 %", line(done(HIGH_ROW, 1.003, 5), HIGH_ROW,
            VeTableCells.View.VE));
        String error = line(done(LIGHT_ROW, 0.956, 5), LIGHT_ROW, VeTableCells.View.ERROR);
        assertTrue(error.startsWith("Average 4.4 % rich · band ± 5 % · (-"), error);
    }

    @Test
    void aNarrowBoxDropsTheWordAverageBeforeItCutsTheBand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel label = new JLabel();
            FontMetrics metrics = label.getFontMetrics(label.getFont());
            String shorter = "4.4 % rich · band ± 5 %";
            assertEquals(shorter, VeCellTarget.fitted("Average " + shorter + " · (-0.63 AFR)", metrics,
                metrics.stringWidth(shorter)));
        });
    }

    /** An INI the tab cannot read: a sentence for the tuner, the exception itself in the console's log. */
    @Test
    void anUnreadableTuneShowsNoJavaText() throws Exception, IniParsingException {
        IniFileModel broken = VeAutotuneTestModel.brokenIni();
        SwingUtilities.invokeAndWait(() -> {
            com.rusefi.ui.UIContext context = new com.rusefi.ui.UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(broken);
            context.fireConfigImageChanged(VeAutotuneTestModel.image(true));
            VeAutotunePane pane = new VeAutotunePane(context, VeOldLimits.node());
            List<Throwable> logged = new ArrayList<>();
            pane.errorLog = (text, why) -> logged.add(why);
            pane.refresh();
            assertEquals("VE Autotune cannot read this tune. Check the INI and the tune.", pane.status.getText());
            assertFalse(logged.isEmpty(), "the log has the reason");
            String why = logged.get(0).getMessage();
            assertTrue(why.contains("noSuchTable"), why);
            assertFalse(pane.detailsText().contains("noSuchTable"), pane.detailsText());
        });
    }
}
