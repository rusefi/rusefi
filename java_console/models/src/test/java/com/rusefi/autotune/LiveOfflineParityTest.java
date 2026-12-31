package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.logview.CsvLogReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Compares live corrections with replay of the same polls at each confirmed RAM change. */
class LiveOfflineParityTest {
    @Test
    void continuousLiveRunMatchesReplaysAtSuccessiveRamBoundaries(@TempDir Path folder)
            throws Exception, IniParsingException {
        IniFileModel model = ini();
        ConfigurationImage start = image(true);
        ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(start, null);
        AutotuneSession session = new AutotuneSession(model, start);
        LiveTuning live = session.beginLive(new boolean[]{true, true});
        live.start(ecu, 0);
        int poll = 0;
        int[][] points = {{2000, 50}, {3000, 70}, {4000, 50}, {2000, 70}};
        for (int step = 0; step < points.length; step++) {
            ConfigurationImage before = ecu.ram.clone();
            double error = step % 2 == 0 ? .04 : -.04;
            Map<String, Double> values = new TreeMap<>(frame(true, points[step][0], points[step][1],
                1 + error, 1 - error));
            StringBuilder log = new StringBuilder("Time");
            for (String key : values.keySet()) {
                log.append('\t').append(key);
            }
            log.append("\nms");
            for (String ignored : values.keySet()) {
                log.append("\t-");
            }
            for (int n = 0; n < 500; n++, poll++) {
                session.add(poll * .04, values, true);
                log.append('\n').append(n * 40);
                for (double value : values.values()) {
                    log.append('\t').append(value);
                }
            }
            // Offline replay has a fixed calibration. Replay each segment against its actual starting RAM.
            Path report = folder.resolve("step-" + step);
            OfflineAnalysis.writeReport(model, before, CsvLogReader.read(new StringReader(log.toString())), report);
            ConfigurationImage expected = before.clone();
            java.nio.ByteBuffer bytes = java.nio.ByteBuffer.wrap(expected.getContent()).order(before.getByteOrder());
            List<String> rows = Files.readAllLines(report.resolve("cells.csv"));
            for (String line : rows.subList(1, rows.size())) {
                String[] fields = line.split(",");
                int offset = fields[0].equals("veTable") ? 18 : 58;
                int index = Integer.parseInt(fields[1]) * 5 + Integer.parseInt(fields[2]);
                bytes.putShort(offset + 2 * index, (short) Math.round(Double.parseDouble(fields[6]) * 10));
            }
            live.tick(poll * .04, true, null);
            live.tick(poll * .04 + .01, true, null);
            assertEquals(step + 1, ecu.edits);
            assertFalse(java.util.Arrays.equals(before.getContent(), expected.getContent()));
            assertArrayEquals(expected.getContent(), ecu.ram.getContent(), "step " + step);
        }
    }

    @Test
    void identicalSteadyPollsOfferTheSameFirstCorrectionOnBothBanks(@TempDir Path folder)
            throws Exception, IniParsingException {
        IniFileModel model = ini();
        ConfigurationImage start = image(true);
        byte[] original = start.getContent().clone();
        AutotuneSession session = new AutotuneSession(model, start);
        LiveTuning live = session.beginLive(new boolean[]{true, true});
        Map<String, Double> values = new TreeMap<>(frame(true, 2000, 50, 1.04, .96));
        StringBuilder log = new StringBuilder("Time");
        for (String name : values.keySet()) {
            log.append('\t').append(name);
        }
        log.append("\nms");
        for (String ignored : values.keySet()) {
            log.append("\t-");
        }
        // Hold RAM fixed until the first decision, just as the read-only replay does.
        for (int i = 0; i <= 500; i++) {
            session.add(i * .04, values, true);
            log.append('\n').append(i * 40);
            for (double value : values.values()) {
                log.append('\t').append(value);
            }
        }
        ConfigurationImage next = live.simulate(20, start);
        Path report = folder.resolve("report");
        OfflineAnalysis.writeReport(model, start, CsvLogReader.read(new StringReader(log.toString())), report);
        List<String> rows = Files.readAllLines(report.resolve("cells.csv"));
        assertEquals(41, rows.size());
        int changes = 0;
        ConfigurationImage expected = start.clone();
        java.nio.ByteBuffer ve = java.nio.ByteBuffer.wrap(expected.getContent()).order(start.getByteOrder());
        for (String line : rows.subList(1, rows.size())) {
            String[] fields = line.split(",");
            int bank = fields[0].equals("veTable") ? 0 : 1;
            int row = Integer.parseInt(fields[1]);
            int col = Integer.parseInt(fields[2]);
            CellProposal proposal = live.proposal(bank, row, col);
            double offered = Double.parseDouble(fields[6]);
            ve.putShort(18 + 40 * bank + 2 * (5 * row + col), (short) Math.round(offered * 10));
            assertEquals(proposal.newVe, offered, 1e-6, line);
            if (offered != Double.parseDouble(fields[5])) {
                changes++;
                assertEquals(1, row);
                assertEquals(1, col);
                assertEquals(bank == 0, offered > proposal.oldVe);
                assertEquals(proposal.wantedPercent, Double.parseDouble(fields[12]), .001);
            }
        }
        assertEquals(2, changes);
        assertArrayEquals(expected.getContent(), next.getContent());
        assertFalse(java.util.Arrays.equals(original, next.getContent()));
        assertArrayEquals(original, start.getContent());
    }
}
