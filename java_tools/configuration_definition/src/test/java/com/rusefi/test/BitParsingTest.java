package com.rusefi.test;

import com.rusefi.ReaderStateImpl;
import com.rusefi.TsFileContent;
import com.rusefi.output.TSProjectConsumer;
import com.rusefi.util.Output;
import org.junit.jupiter.api.Test;

import java.io.*;

import static com.rusefi.AssertCompatibility.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class BitParsingTest {
    @Test
    public void testBitParser() {
        ReaderStateImpl state = new ReaderStateImpl();

        String inputString = "struct pid_s\n" +
                ReaderStateImpl.BIT + " fieldName,\"true\",\"false\"\n" +
                ReaderStateImpl.BIT + " fieldName2,\"si\",\"nada\";comment\n" +
                "end_struct\n";

        StringWriter sw = new StringWriter();

        TSProjectConsumer javaFieldsConsumer = new TSProjectConsumer("", state) {
            @Override
            protected void writeTunerStudioFile(String tsPath, String fieldsSection) throws IOException {
                writeContent(fieldsSection, new TsFileContent("", ""), createOutput(sw));
            }
        };
        state.setHeaderMessage("test");
        state.readBufferedReader(inputString, javaFieldsConsumer);

        System.out.printf("start[" + sw + "]end");

        assertTrue(sw.toString().contains("\"false\", \"true\""));
        assertTrue(sw.toString().contains("\"nada\", \"si\""));
    }

    @Test
    public void test35Bits() {
        ReaderStateImpl state = new ReaderStateImpl();

        StringBuilder input = new StringBuilder("struct bit_s\n");
        for (int i = 0; i < 35; i++) {
            input.append(ReaderStateImpl.BIT).append(i == 31 ? " unusedBit_" : " fieldName").append(i).append(",\"true\",\"false\"\n");
        }
        input.append("int16_t maxValue;Output Max Duty Cycle;\"\", 1, 0, -30000, 30000, 0\n");
        input.append("end_struct\n");

        StringWriter sw = new StringWriter();

        TSProjectConsumer javaFieldsConsumer = new TSProjectConsumer("", state) {
            @Override
            protected void writeTunerStudioFile(String tsPath, String fieldsSection) throws IOException {
                writeContent(fieldsSection, new TsFileContent("", ""), createOutput(sw));
            }
        };
        state.setHeaderMessage("test");
        state.readBufferedReader(input.toString(), javaFieldsConsumer);

        String result = sw.toString();
        System.out.println(result);

        // bits roll over into a new 32-bit word after [31:31]
        assertTrue(result.contains("fieldName0 = bits, U32, 0, [0:0], \"false\", \"true\""));
        assertTrue(!result.contains("[31:31]"));
        assertTrue(result.contains("fieldName32 = bits, U32, 4, [0:0], \"false\", \"true\""));
        assertTrue(result.contains("fieldName34 = bits, U32, 4, [2:2], \"false\", \"true\""));
        assertTrue(result.contains("maxValue = scalar, S16, 8, \"\", 1, 0, -30000, 30000, 0"));
    }

    @Test
    public void rejectsActiveLastBitInEachWord() {
        for (int forbiddenPosition : new int[]{31, 63}) {
            StringBuilder input = new StringBuilder("struct bit_s\n");
            for (int i = 0; i <= forbiddenPosition; i++) {
                input.append("bit ").append(i == 31 && i != forbiddenPosition ? "unusedBit_" : "fieldName")
                        .append(i).append("\n");
            }
            input.append("end_struct\n");
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> new ReaderStateImpl().readBufferedReader(input.toString()));
            assertTrue(error.getMessage().contains("fieldName" + forbiddenPosition));
            assertTrue(error.getMessage().contains("bit_s"));
            assertTrue(error.getMessage().contains("bit 31"));
        }
    }

    private Output createOutput(StringWriter sw) {
        return new Output() {
            @Override
            public void write(String line) {
                sw.write(line);
            }

            @Override
            public void close() {

            }
        };
    }
}
