package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AutotuneSessionTest {
    private static Map<String, Double> frame() {
        return AutotuneTestModel.frame(true, 2000, 50, 1.08, 0.94);
    }

    @Test
    void previewRetainsItsOwnEvidenceWhileTheSessionContinues() throws IniParsingException {
        ConfigurationImage image = AutotuneTestModel.image(true);
        byte[] original = image.getContent().clone();
        AutotuneSession session = new AutotuneSession(AutotuneTestModel.ini(), image);
        assertTrue(session.channels().contains("VBatt"));
        assertTrue(session.channels().contains("lambdaValue2"));
        assertThrows(UnsupportedOperationException.class, () -> session.channels().clear());

        AutotuneSession.Result initial = session.snapshot();
        assertEquals(2, initial.tables.size());
        AutotuneSession.Table rear = initial.tables.get(0);
        assertEquals("veTable", rear.name);
        assertEquals(20, rear.cells.size());
        assertThrows(UnsupportedOperationException.class, () -> initial.tables.clear());
        assertThrows(UnsupportedOperationException.class, () -> rear.cells.clear());
        assertThrows(UnsupportedOperationException.class, () -> rear.rejectedSeconds.clear());

        List<AutotuneSession.Decision> decisions = new ArrayList<>();
        session.setListener(decisions::add);
        Map<String, Double> input = frame();
        for (int i = 0; i < 300; i++) {
            session.add(i * 0.05, input, true);
            input.clear();
            input.putAll(frame());
        }
        input.clear();
        AutotuneSession.Result preview = session.snapshot();
        assertTrue(preview.pendingFrames > 0);
        assertTrue(decisions.size() < 600);
        AutotuneSession.Result end = session.finish();
        assertSame(end, session.finish());
        assertSame(end, session.snapshot());
        assertEquals(600, decisions.size());
        assertEquals(0, end.pendingFrames);
        assertThrows(IllegalStateException.class, () -> session.add(15, frame(), true));

        AutotuneSession.Cell learned = end.tables.get(0).cells.get(6);
        assertEquals(1, learned.row);
        assertEquals(1, learned.column);
        assertEquals(2000, learned.x);
        assertEquals(50, learned.y);
        assertTrue(learned.hits > 0);
        assertTrue(learned.proposal.newVe > learned.proposal.oldVe);
        CellProposal front = end.tables.get(1).cells.get(6).proposal;
        assertTrue(front.newVe < front.oldVe);
        assertEquals(0, rear.cells.get(6).hits);
        assertEquals(CellProposal.Status.NO_DATA, rear.cells.get(6).proposal.status);
        assertTrue(rear.rejectedSeconds.isEmpty());
        assertArrayEquals(original, image.getContent());
    }

    @Test
    void delayBufferOwnsItsFramesAndPausesDoNotAccumulateEvidence() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(AutotuneTestModel.ini(), AutotuneTestModel.image(true));
        List<AutotuneSession.Decision> decisions = new ArrayList<>();
        session.setListener(decisions::add);
        Map<String, Double> input = frame();
        for (int i = 0; i < 120; i++) {
            session.add(i * 0.05, input, false);
            input.clear();
            input = frame();
        }
        assertTrue(session.snapshot().tables.get(0).cells.stream().allMatch(cell -> cell.hits == 0));
        assertTrue(decisions.stream().anyMatch(point -> !point.collecting && point.table.equals("veTable")
            && Math.abs(point.alignedLambda - 1.08) < 1e-6));

        session.add(6, input, true);
        input.remove("VBatt");
        for (int i = 121; i < 200; i++) {
            session.add(i * 0.05, input, true);
        }
        AutotuneSession.Table table = session.finish().tables.get(0);
        assertTrue(table.rejectedSeconds.get(RejectReason.FILTERED) > 3);
        assertTrue(decisions.stream().anyMatch(point -> point.time == 6 && point.collecting && point.rejection == null));
    }

    @Test
    void invalidTimesCannotPoisonTheClock() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(AutotuneTestModel.ini(), AutotuneTestModel.image(true));
        assertThrows(IllegalArgumentException.class, () -> session.add(Double.POSITIVE_INFINITY, frame(), true));
        session.add(1, frame(), true);
        session.add(1, frame(), true);
        session.add(0.9, frame(), true);
        session.add(1.05, frame(), true);
        assertEquals(2, session.finish().ignoredFrames);
    }
}
