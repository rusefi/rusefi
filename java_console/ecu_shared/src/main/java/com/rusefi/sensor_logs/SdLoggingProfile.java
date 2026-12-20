package com.rusefi.sensor_logs;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.config.FieldType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

/** A resolved snapshot of the editor selection for one firmware definition. */
public final class SdLoggingProfile {
    private static final String MASK = "sdLoggingFieldMask";
    private static final String SCHEMA = "sdLoggingSchemaId";
    private static final String ENABLED = "useCustomSdLoggingProfile";
    private static final String CHANNELS = "sdLogChannels";
    private final List<String> names = new ArrayList<>();
    private final byte[] mask;
    private final int maskOffset;
    private final int schemaOffset;
    private final EnumIniField enabled;
    private final boolean full;
    private final int schema;
    private final Set<String> unavailable = LoggingProfile.channelSet();
    // Each MLG record includes its prefix, checksum and packed Time.
    private int selectedBytes = 9;
    private int fullBytes = 9;
    private int selectedCount = 1;

    public static boolean supported(IniFileModel ini) {
        if (ini == null || !ini.getDefines().containsKey(CHANNELS + "0")) {
            return false;
        }
        Map<String, IniField> fields = ini.getAllIniFields();
        return fields.get(MASK) instanceof ArrayIniField && ((ArrayIniField) fields.get(MASK)).getType() == FieldType.UINT8
                && fields.get(SCHEMA) instanceof ScalarIniField && fields.get(SCHEMA).getSize() == 4
                && fields.get(ENABLED) instanceof EnumIniField;
    }

    public SdLoggingProfile(IniFileModel ini, LoggingProfile profile) {
        Map<String, IniField> fields = ini.getAllIniFields();
        mask = new byte[fields.get(MASK).getSize()];
        maskOffset = fields.get(MASK).getOffset();
        schemaOffset = fields.get(SCHEMA).getOffset();
        enabled = (EnumIniField) fields.get(ENABLED);
        full = profile.isFull();
        // [tag:sd_logging_profile] Use the connected INI's generated order, including
        // positions reserved for modules excluded from this firmware build.
        for (int start = 0; ini.getDefines().containsKey(CHANNELS + start); start += 32) {
            names.addAll(ini.getDefines().get(CHANNELS + start));
        }
        if (names.isEmpty() || names.size() > mask.length * 8) {
            throw new IllegalArgumentException("Invalid SD logging channel list");
        }
        CRC32 crc = new CRC32();
        crc.update(String.join("\n", names).getBytes(StandardCharsets.UTF_8));
        schema = (int) (crc.getValue() & 0x7fffffffL);
        if (!full) {
            unavailable.addAll(profile.channels(ini));
        }
        for (int id = 0; id < names.size(); id++) {
            String name = names.get(id);
            IniField field = ini.getAllOutputChannels().get(name);
            if (field == null) {
                continue;
            }
            int size = field.getSize();
            fullBytes += size;
            if (full || unavailable.remove(name)) {
                if (!full) {
                    mask[id / 8] |= 1 << (id % 8);
                }
                selectedBytes += size;
                selectedCount++;
            }
        }
    }

    public int schemaId() {
        return schema;
    }

    public int storedSchemaId(ConfigurationImage image) {
        return image.getByteBuffer(schemaOffset, 4).getInt();
    }

    public boolean isEnabled(ConfigurationImage image) {
        return image.readNumericValue(enabled) != 0;
    }

    /** Only decode IDs against their original schema. The ECU falls back to full on mismatch. */
    public List<String> selectedChannels(ConfigurationImage image) {
        List<String> selected = new ArrayList<>();
        if (isEnabled(image) && storedSchemaId(image) == schema) {
            for (int id = 0; id < names.size(); id++) {
                if ((image.getContent()[maskOffset + id / 8] & (1 << (id % 8))) != 0) {
                    selected.add(names.get(id));
                }
            }
        }
        return selected;
    }

    public List<String> unavailableChannels() {
        return new ArrayList<>(unavailable);
    }

    public void apply(ConfigurationImage image) {
        System.arraycopy(mask, 0, image.getContent(), maskOffset, mask.length);
        image.getByteBuffer(schemaOffset, 4).putInt(full ? 0 : schema);
        image.setBitValue(enabled, full ? 0 : 1);
    }

    public String estimate() {
        if (full) {
            return "Estimated " + fullBytes + " bytes per record with all available SD fields.";
        }
        long reduction = Math.round(100.0 * (fullBytes - selectedBytes) / fullBytes);
        String estimate = "Estimated " + selectedCount + " fields including Time, " + selectedBytes
                + " bytes per record (" + fullBytes + " full, " + reduction + "% smaller)."
                + "\nBoard features can reduce the actual field count.";
        if (!unavailable.isEmpty()) {
            estimate += "\nUnavailable on SD (" + unavailable.size() + "): "
                    + String.join(", ", new ArrayList<>(unavailable).subList(0, Math.min(5, unavailable.size())));
        }
        return estimate;
    }
}
