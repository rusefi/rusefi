package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Drives two banks with opposite fueling errors and checks that both settle inside the target band. */
class LiveConvergenceTest {
    // One exact bin per bank. The simulated mixture responds to acknowledged RAM, never a proposal.
    private static double ve(ConfigurationImage image, int bank) {
        return .1 * ByteBuffer.wrap(image.getContent()).order(image.getByteOrder()).getShort(30 + bank * 40);
    }

    @Test
    void oppositeBankErrorsConvergeAndStayInsideTheDeadband() throws IniParsingException {
        for (double bias : new double[]{.12, -.12}) {
            ConfigurationImage start = image(true);
            ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(start, null);
            AutotuneSession session = new AutotuneSession(ini(), start);
            LiveTuning live = session.beginLive(new boolean[]{true, true});
            live.start(ecu, 0);
            double rearTarget = ve(start, 0) * (1 + bias);
            double frontTarget = ve(start, 1) * (1 - bias);
            int settledWrites = 0;
            for (int poll = 0; poll < 1500; poll++) {
                double now = poll * .04;
                double rear = ve(ecu.ram, 0);
                double front = ve(ecu.ram, 1);
                double rearLambda = rearTarget / rear;
                double frontLambda = frontTarget / front;
                Map<String, Double> values = frame(true, 2000, 50, rearLambda, frontLambda);
                values.put("currentVe", rear);
                values.put("ve2value", front);
                session.add(now, values, true);
                if (poll % 3 == 2) {
                    live.tick(now, true, null);
                }
                if (poll == 999) {
                    settledWrites = ecu.edits;
                    assertTrue(settledWrites > 0);
                }
                if (poll >= 1000) {
                    assertEquals(1, rearLambda, .02, "rear");
                    assertEquals(1, frontLambda, .02, "front");
                    assertEquals(settledWrites, ecu.edits);
                }
            }
            live.stop("Stop");
            ConfigurationImage expected = start.clone();
            for (int offset : new int[]{30, 70}) {
                System.arraycopy(ecu.ram.getContent(), offset, expected.getContent(), offset, 2);
            }
            assertArrayEquals(expected.getContent(), ecu.ram.getContent());
        }
    }
}
