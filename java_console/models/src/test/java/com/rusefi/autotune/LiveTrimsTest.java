package com.rusefi.autotune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveTrimsTest {
    private final AutotuneSession session = new AutotuneSession(ini(), ltftCorrecting(image(true)));
    private final LiveTrims live = session.enableLiveTrims();
    private final byte[] page = ltftPage(trims(0.08), trims(-0.04));

    LiveTrimsTest() throws IniParsingException {
    }

    private void poll(double time, double uptime, double pending) {
        Map<String, Double> values = frame(true, 2000, 50, 1, 1);
        values.put(LtftTrims.LOAD_PENDING, pending);
        values.put(LtftTrims.LOAD_ERROR, 0.0);
        values.put(LtftTrims.UPTIME, uptime);
        session.add(time, values, false);
    }

    private double grid() {
        return session.snapshot().tables.get(0).cell(0, 0).proposal.newVe;
    }

    @Test
    void missingReplyDoesNotBlockLaterReads() {
        poll(1, 20, 0);
        LiveTrims.Request lost = live.request(1000);
        assertNotNull(lost);
        assertNull(live.request(5999));
        LiveTrims.Request replacement = live.request(6000);
        assertNotNull(replacement);
        live.complete(lost, page, 6001);
        assertNull(live.verified());
        live.complete(replacement, page, 6002);
        assertNotNull(live.verified());
    }

    @Test
    void resumedEvidenceRequiresNewTrimProofAndIgnoresTheOldReply() {
        double base = grid();
        for (int n = 0; n < 150; n++) {
            Map<String, Double> values = frame(true, 2000, 50, 1, 1);
            values.put(LtftTrims.LOAD_PENDING, 0.0);
            values.put(LtftTrims.LOAD_ERROR, 0.0);
            session.add(n * .04, values, true);
        }
        live.complete(live.request(6000), page, 6100);
        assertNotEquals(base, grid());
        LiveTrims.Request old = live.request(8100);
        assertNotNull(old);
        assertTrue(session.resumePreview(ltftCorrecting(image(true)), true));
        assertTrue(session.snapshot().tables.get(0).cell(1, 1).hits > 0);
        assertEquals(base, grid());
        assertNotNull(session.review(Collections.emptyMap()).refusal);
        poll(9, 30, 0);
        LiveTrims.Request fresh = live.request(9000);
        assertNotNull(fresh);
        live.complete(old, page, 9010);
        assertEquals(base, grid());
        live.complete(fresh, ltftPage(trims(-.04), trims(.08)), 9020);
        assertEquals(base * .96, grid(), .01);
    }

    @Test
    void gridAndReviewShareOneReadAndExpireTogether() {
        double base = grid();
        assertNull(live.request(0));
        poll(1, 20, 0);
        LiveTrims.Request request = live.request(1000);
        assertEquals(LTFT_PAGE, request.page);
        assertEquals(page.length, request.size);
        assertNull(live.request(1100));
        live.complete(request, page, 1200);
        assertEquals(base * 1.08, grid(), 0.01);
        assertEquals(grid(), session.review(Collections.emptyMap()).banks.get(0).proposedVe(0, 0));
        assertNotNull(live.request(6100));
        assertEquals(base, grid());
        assertNotNull(session.review(Collections.emptyMap()).refusal);
    }

    @Test
    void pendingRestartDisconnectAndBadReadsRejectOldData() {
        double base = grid();
        poll(1, 20, 1);
        assertNull(live.request(100));
        poll(2, 21, 0);
        LiveTrims.Request old = live.request(200);
        poll(3, 1, 0);
        live.complete(old, page, 300);
        assertEquals(base, grid());
        LiveTrims.Request next = live.request(400);
        live.disconnect();
        live.complete(next, page, 500);
        assertEquals(base, grid());
        poll(4, 2, 0);
        live.complete(live.request(600), page, 650);
        assertNotEquals(base, grid());
        live.complete(live.request(2700), new byte[3], 2800);
        assertEquals(base, grid());
        assertNotNull(session.review(Collections.emptyMap()).refusal);
    }

    @Test
    void unprovenOrLateReadCannotEnableReview() {
        Map<String, Double> values = frame(true, 2000, 50, 1, 1);
        values.put(LtftTrims.LOAD_PENDING, 0.0);
        values.put(LtftTrims.LOAD_ERROR, 1.0);
        values.put(LtftTrims.SD_PRESENT, 1.0);
        values.put(LtftTrims.HITS, 0.0);
        session.add(1, values, false);
        live.complete(live.request(1), ltftPage(trims(0), trims(0)), 2);
        assertNotNull(session.review(Collections.emptyMap()).refusal);
        poll(2, 20, 0);
        live.complete(live.request(3000), page, 9100);
        assertNotNull(session.review(Collections.emptyMap()).refusal);
    }
}
