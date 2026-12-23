package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.io.DataListener;
import com.rusefi.NamedThreadFactory;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.basic.UiHelper;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Visual sandbox for {@link VeAutotunePane}: a mocked {@link BinaryProtocol} holds a small tune and a
 * simulated engine feeds output-channel frames that pass every sample filter.
 * <p>
 * The engine has its own "true" VE surface while the tune's VE table starts up to 12% off. The
 * operating point walks the table one cell at a time, and measured lambda follows the remaining VE
 * error with a closed-loop correction taking up half of it, so Start collects real corrections and
 * each Apply (within the step limits in force) moves the table toward the true surface.
 */
public class VeAutotunePaneSandbox {
    private static final int BINS = 16;
    private static final int TICK_MILLIS = 50;
    /**
     * The pane judges every frame (20 per second here). After each step to a new cell the first
     * VeAutotuneEngine.STEADY_AFTER is not steady, so each cell gets about 1.1 s, over 20 samples.
     */
    private static final int DWELL_MILLIS = 1500;

    private static final int VE_RPM_BINS_OFFSET = 4;
    private static final int VE_LOAD_BINS_OFFSET = VE_RPM_BINS_OFFSET + 2 * BINS;
    private static final int VE_TABLE_OFFSET = VE_LOAD_BINS_OFFSET + 2 * BINS;
    private static final int LAMBDA_RPM_BINS_OFFSET = VE_TABLE_OFFSET + 2 * BINS * BINS;
    private static final int LAMBDA_LOAD_BINS_OFFSET = LAMBDA_RPM_BINS_OFFSET + 2 * BINS;
    private static final int LAMBDA_TABLE_OFFSET = LAMBDA_LOAD_BINS_OFFSET + 2 * BINS;
    private static final int PAGE_SIZE = LAMBDA_TABLE_OFFSET + BINS * BINS;
    private static final int OUTPUTS_SIZE = 24;

    /** Same names and shapes as the firmware .ini, cut down to what VE analysis reads. */
    private static final String INI = "[MegaTune]\n"
        + "signature = \"rusEFI VE autotune sandbox\"\n"
        + "[Constants]\n"
        + "endianness = little\n"
        + "nPages = 1\n"
        + "pageSize = " + PAGE_SIZE + "\n"
        + "pageReadCommand = \"R%2i%2o%2c\"\n"
        + "page = 1\n"
        + "useLambdaOnInterface = bits, U32, 0, [0:0], \"AFR\", \"Lambda\"\n"
        + "veRpmBins = array, U16, " + VE_RPM_BINS_OFFSET + ", [16], \"RPM\", 1, 0, 0, 18000, 0\n"
        + "veLoadBins = array, U16, " + VE_LOAD_BINS_OFFSET + ", [16], \"kPa\", 1, 0, 0, 650, 0\n"
        + "veTable = array, U16, " + VE_TABLE_OFFSET + ", [16x16], \"%\", 0.1, 0, 0, 999, 1\n"
        + "lambdaRpmBins = array, U16, " + LAMBDA_RPM_BINS_OFFSET + ", [16], \"RPM\", 1, 0, 0, 18000, 0\n"
        + "lambdaLoadBins = array, U16, " + LAMBDA_LOAD_BINS_OFFSET + ", [16], \"\", 1, 0, 0, 1000, 0\n"
        + "lambdaTable = array, U08, " + LAMBDA_TABLE_OFFSET + ", [16x16], \"lambda\","
        + " { useLambdaOnInterface ? 1/147 : 1/10 }, 0, 0.6, 1.5, 2\n"
        + "[OutputChannels]\n"
        + "ochBlockSize = " + OUTPUTS_SIZE + "\n"
        + "RPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
        + "coolant = scalar, S16, 2, \"deg C\", 0.01, 0\n"
        + "TPSValue = scalar, S16, 4, \"%\", 0.01, 0\n"
        + "lambdaValue = scalar, U16, 6, \"\", 1.0E-4, 0\n"
        + "VBatt = scalar, U16, 8, \"V\", 0.001, 0\n"
        + "Gego = scalar, U16, 10, \"%\", 0.01, 0\n"
        + "afrGasolineScale = scalar, U16, 12, \"AFR\", 0.001, 0\n"
        + "veTableYAxisDisplay = scalar, U16, 14, \"kPa\", 0.01, 0\n"
        + "afrTableYAxisDisplay = scalar, U16, 16, \"kPa\", 0.01, 0\n"
        + "deltaTps = scalar, F32, 20, \"%\", 1, 0\n"
        + "egoCorrectionForVeAnalyze = { Gego }\n"
        + "veAnalyzeAfrLambda1 = { useLambdaOnInterface ? lambdaValue : afrGasolineScale }\n"
        + "[TableEditor]\n"
        + "table = veTableTbl, veTableMap, \"VE Table\", 1\n"
        + "xBins = veRpmBins, RPMValue\n"
        + "yBins = veLoadBins, veTableYAxisDisplay\n"
        + "zBins = veTable\n"
        + "table = veAnalyzeTargetTableTbl, veAnalyzeTargetTableMap, \"VE Analyze Target\", 1\n"
        + "xBins = lambdaRpmBins, RPMValue\n"
        + "yBins = lambdaLoadBins, afrTableYAxisDisplay\n"
        + "zBins = lambdaTable\n"
        + "[VeAnalyze]\n"
        + "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
        + "filter = minRPMFilter, \"Minimum RPM\", RPMValue, <, 500, , true\n"
        + "filter = minCltFilter, \"Minimum CLT\", coolant, <, 60, , true\n"
        + "filter = deltaTps, \"dTPS\", deltaTps, >, 50, , true\n"
        + "filter = VBatt, \"VBatt\", VBatt, <, 12, , true\n"
        + "filter = minTps, \"Minimum TPS\", TPSValue, <, 1, , true\n"
        + "filter = std_Custom\n";

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
        new NamedThreadFactory("VeAutotuneSandbox-Engine", true));
    private final long startMillis = System.currentTimeMillis();

    public static void main(String[] args) throws IniParsingException {
        new VeAutotunePaneSandbox().start();
    }

    private void start() throws IniParsingException {
        RawIniFile content = IniFileReaderUtil.read(new ByteArrayInputStream(INI.getBytes(StandardCharsets.UTF_8)));
        IniFileModel ini = IniFileReaderUtil.readIniFile(content, "", new IniFileMetaInfoImpl(content));
        ConfigurationImage image = createTune();

        UIContext context = new UIContext();
        AbstractIoStream noStream = new AbstractIoStream() {
            @Override
            public void setInputListener(DataListener listener) {
            }

            @Override
            public IncomingDataBuffer getDataBuffer() {
                return createDataBuffer();
            }
        };
        // Working tune and ECU RAM are the same image, so the pane always sees them in sync.
        context.getLinkManager().setBinaryProtocolForTests(new BinaryProtocol(context.getLinkManager(), noStream) {
            @Override
            public ConfigurationImage getControllerConfiguration() {
                return image;
            }

            @Override
            public IniFileModel getIniFileNullable() {
                return ini;
            }
        });
        context.iniFileState.setIniFileModelForTest(ini);

        SwingUtilities.invokeLater(() -> {
            // the console theme; -Dconsole.theme=dark selects the dark one [tag:console_dark_mode]
            UiHelper.configureLaf();
            // Stands in for the Tuning tab: Apply edits the tune the simulated engine runs on.
            context.setTuneEditor(edit -> {
                edit.accept(image);
                context.fireConfigImageChanged(image);
                return true;
            });
            context.fireConfigImageChanged(image);
            JFrame frame = new JFrame("VE Autotune Sandbox");
            frame.add(new VeAutotunePane(context));
            frame.setSize(new Dimension(1400, 820));
            frame.setLocationRelativeTo(null);
            frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
            frame.setVisible(true);
        });

        ArrayIniField veTable = (ArrayIniField) ini.findIniField("veTable").orElseThrow(IllegalStateException::new);
        scheduler.scheduleAtFixedRate(() -> {
            try {
                SensorCentral.getInstance().grabSensorValues(engineFrame(veTable, image), ini, image);
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }, 0, TICK_MILLIS, TimeUnit.MILLISECONDS);
    }

    private static double rpmBin(int index) {
        return 800 + 450 * index;
    }

    private static double loadBin(int index) {
        return 20 + 10 * index;
    }

    /** What the engine actually breathes: rises with load, peaks around 4200 RPM. */
    private static double trueVe(double rpm, double load) {
        double peak = (rpm - 4200) / 2200;
        return 40 + 0.3 * load + 18 * Math.exp(-peak * peak);
    }

    /** Stoichiometric at cruise, richer as load rises. */
    private static double targetLambda(double load) {
        return load < 90 ? 1 : Math.max(0.85, 1 - (load - 90) * 0.002);
    }

    private static ConfigurationImage createTune() {
        ByteBuffer tune = ByteBuffer.allocate(PAGE_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        tune.putInt(0, 1); // useLambdaOnInterface
        for (int i = 0; i < BINS; i++) {
            tune.putShort(VE_RPM_BINS_OFFSET + 2 * i, (short) rpmBin(i));
            tune.putShort(VE_LOAD_BINS_OFFSET + 2 * i, (short) loadBin(i));
            tune.putShort(LAMBDA_RPM_BINS_OFFSET + 2 * i, (short) rpmBin(i));
            tune.putShort(LAMBDA_LOAD_BINS_OFFSET + 2 * i, (short) loadBin(i));
        }
        for (int row = 0; row < BINS; row++) {
            for (int col = 0; col < BINS; col++) {
                double rpm = rpmBin(col);
                double load = loadBin(row);
                // An untuned starting point: regions up to 12% rich or lean.
                double error = 1 + 0.12 * Math.sin(rpm / 900) * Math.cos(load / 25);
                int cell = row * BINS + col;
                tune.putShort(VE_TABLE_OFFSET + 2 * cell, (short) Math.round(trueVe(rpm, load) * error * 10));
                tune.put(LAMBDA_TABLE_OFFSET + cell, (byte) Math.round(targetLambda(load) * 147));
            }
        }
        return ConfigurationImageTestHelper.newLittleEndian(tune.array());
    }

    private byte[] engineFrame(ArrayIniField veTable, ConfigurationImage image) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        // Walk the table cell by cell from the top displayed row (highest load) down, wandering a
        // little around each cell's center.
        int cell = (int) ((System.currentTimeMillis() - startMillis) / DWELL_MILLIS % (BINS * BINS));
        int row = BINS - 1 - cell / BINS;
        int col = row % 2 == 0 ? cell % BINS : BINS - 1 - cell % BINS;
        double rpm = rpmBin(col) + random.nextDouble(-90, 90);
        double load = loadBin(row) + random.nextDouble(-2, 2);

        // Fuel follows the tune's VE and air the true VE, so their ratio is the open-loop lambda error.
        double tuneVe = ConfigurationImageGetterSetter.getArrayValues(veTable, image)[row][col];
        double error = trueVe(rpm, load) / tuneVe;
        // Closed loop has trimmed half of the error out, within its ±10% authority.
        double ego = Math.max(0.9, Math.min(1.1, 1 + (error - 1) / 2));
        double lambda = targetLambda(load) * error / ego * (1 + random.nextDouble(-0.01, 0.01));

        // The first byte of an output-channels reply is the response code; channels follow.
        ByteBuffer reply = ByteBuffer.allocate(1 + OUTPUTS_SIZE);
        reply.position(1);
        ByteBuffer outputs = reply.slice().order(ByteOrder.LITTLE_ENDIAN);
        outputs.putShort(0, (short) rpm);
        outputs.putShort(2, (short) ((88 + random.nextDouble(-0.5, 0.5)) * 100)); // coolant
        outputs.putShort(4, (short) (Math.min(100, 4 + (load - 20) * 0.64) * 100)); // TPS
        outputs.putShort(6, (short) Math.round(lambda * 10000));
        outputs.putShort(8, (short) ((13.9 + random.nextDouble(-0.1, 0.1)) * 1000)); // VBatt
        outputs.putShort(10, (short) Math.round(ego * 100 * 100));
        outputs.putShort(12, (short) Math.round(lambda * 14.7 * 1000));
        outputs.putShort(14, (short) Math.round(load * 100)); // VE table load axis
        outputs.putShort(16, (short) Math.round(load * 100)); // target table load axis
        outputs.putFloat(20, (float) random.nextDouble(-3, 3)); // deltaTps
        return reply.array();
    }
}
