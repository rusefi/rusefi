package com.rusefi.tune.xml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MsqEncodingTest {
    @Test
    void snapshotUsesUtf8RegardlessOfPlatformEncoding(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("before-burn.msq");
        Msq tune = Msq.create(4, "encoding-test");
        tune.page.get(1).constant.add(new Constant("gear", "gear N\u00b0", "1", "0"));
        String label = "caf\u00e9 \u03bb \u65e5\u672c";
        tune.page.get(1).constant.add(new Constant("label", "\u00b5s", label, "0"));
        tune.writeXmlFile(file.toString());

        byte[] bytes = Files.readAllBytes(file);
        String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        assertTrue(xml.contains("encoding=\"UTF-8\""));
        assertTrue(xml.contains("gear N\u00b0"));
        assertTrue(xml.contains(label));
        Msq restored = Msq.readTune(file.toString());
        assertEquals("gear N\u00b0", restored.getConstantsAsMap().get("gear").getUnits());
        assertEquals("1", restored.getConstantsAsMap().get("gear").getValue());
        assertEquals("\u00b5s", restored.getConstantsAsMap().get("label").getUnits());
        assertEquals(label, restored.getConstantsAsMap().get("label").getValue());
    }
}
