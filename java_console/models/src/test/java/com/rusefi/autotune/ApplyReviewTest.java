package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import org.junit.jupiter.api.Test;

import java.nio.ByteOrder;
import java.util.Collections;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks that review uses the supplied working trims and rejects unusable pages and empty bank selections. */
class ApplyReviewTest {
    @Test
    void workingTrimsAreUsedOnlyForTheReview() throws com.rusefi.ini.reader.IniParsingException {
        ConfigurationImage main = ltftCorrecting(image(true));
        byte[] original = main.getContent().clone();
        AutotuneSession session = new AutotuneSession(ini(), main);
        double before = session.snapshot().tables.get(0).cell(0, 0).proposal.newVe;
        assertNotNull(session.review(Collections.emptyMap()).refusal);
        byte[] bytes = ltftPage(trims(0.08), trims(-0.04));
        ConfigurationImage page = new ConfigurationImage(bytes.clone(), ByteOrder.LITTLE_ENDIAN);
        ApplyReview review = session.review(Collections.singletonMap(LTFT_PAGE, page));
        assertNull(review.refusal, review.refusal);
        assertTrue(review.usesTrimPage);
        assertEquals(2, review.banks.size());
        assertEquals(before * 1.08, review.banks.get(0).proposedVe(0, 0), 0.01);
        assertEquals(20, review.banks.get(1).trimOnly);
        assertEquals(before, session.snapshot().tables.get(0).cell(0, 0).proposal.newVe);
        assertArrayEquals(original, main.getContent());
        assertArrayEquals(bytes, page.getContent());
    }

    @Test
    void missingAndCorruptPagesCannotMasqueradeAsZeroTrims() throws com.rusefi.ini.reader.IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), ltftCorrecting(image(true)));
        for (byte[] data : new byte[][]{new byte[8], ltftPage(trims(Double.NaN), trims(0))}) {
            ConfigurationImage page = new ConfigurationImage(data, ByteOrder.LITTLE_ENDIAN);
            ApplyReview refused = session.review(Collections.singletonMap(LTFT_PAGE, page));
            assertNotNull(refused.refusal);
            assertTrue(refused.banks.isEmpty());
        }
        ApplyReview plain = new AutotuneSession(ini(), image(true)).review(Collections.emptyMap());
        assertNull(plain.refusal);
        assertFalse(plain.usesTrimPage);
    }

    @Test
    void emptySelectionDoesNotAllowApply() throws com.rusefi.ini.reader.IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        ApplyReview empty = session.selectedReview(new boolean[]{false, false});
        assertNotNull(session.applyProblem(empty));
        assertEquals(0, empty.learnedCells());
        assertThrows(IllegalArgumentException.class, () -> session.selectedReview(new boolean[1]));
    }
}
