package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.LiveTuning;

import javax.swing.*;
import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/**
 * Captures per-cell changes from starting VE to confirmed RAM at Stop. Later edits and unconfirmed proposals
 * cannot change the exported report.
 */
final class VeSessionCsv {
    private final String csv;

    VeSessionCsv(IniFileModel ini, ConfigurationImage start, ConfigurationImage end,
                 AutotuneSession.Result stopped, LiveTuning live) {
        StringBuilder rows = new StringBuilder("table,row,column,rpm,load,startVe,stopVe,changePercent,hits,steadySeconds,errorPercent\n");
        for (int bank = 0; bank < stopped.tables.size(); bank++) {
            if (!live.selected(bank)) {
                continue;
            }
            AutotuneSession.Table table = stopped.tables.get(bank);
            ArrayIniField field = (ArrayIniField) ini.findIniField(table.name).orElseThrow();
            Double[][] before = ConfigurationImageGetterSetter.getArrayValues(field, start);
            Double[][] after = ConfigurationImageGetterSetter.getArrayValues(field, end);
            String name = table.name.replaceAll("[^a-zA-Z0-9_]", "_");
            for (AutotuneSession.Cell cell : table.cells) {
                double old = before[cell.row][cell.column];
                double current = after[cell.row][cell.column];
                rows.append(name).append(',').append(cell.row).append(',').append(cell.column).append(',')
                    .append(cell.x).append(',').append(cell.y).append(',').append(old).append(',').append(current)
                    .append(',').append(old > 0 ? percent(100 * (current / old - 1)) : "").append(',')
                    .append(cell.hits).append(',').append(cell.steadySeconds).append(',')
                    .append(percent(cell.errorPercent)).append('\n');
            }
        }
        csv = rows.toString();
    }

    private static String percent(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "";
    }

    void write(Path path) throws IOException {
        Files.write(path, csv.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    void saveAs(Component parent) {
        JFileChooser chooser = new JFileChooser();
        TuneFileFolder.openIn(chooser);
        chooser.setSelectedFile(new File("ve-session.csv"));
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws IOException {
                write(file);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException failure) {
                    String reason = failure.getCause() instanceof java.nio.file.FileAlreadyExistsException
                        ? "That file already exists. Choose a new name." : failure.getCause().getMessage();
                    JOptionPane.showMessageDialog(parent, reason, "Could not save VE report", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }
}
