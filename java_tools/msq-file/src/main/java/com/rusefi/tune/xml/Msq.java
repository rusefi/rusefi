package com.rusefi.tune.xml;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.rusefi.tune.ConfigurationImageGetterSetter2;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.opensr5.ini.field.StringIniField;
import com.rusefi.UiVersion;
import com.rusefi.xml.XmlUtil;
import org.jetbrains.annotations.NotNull;

import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.annotation.*;
import java.io.File;
import java.io.IOException;
import java.util.*;

@XmlRootElement
public class Msq {
    public static final Locale TS_INTEGRATION_LOCALE = Locale.US;
    private static final Logging log = Logging.getLogging(Msq.class);

    public List<Page> page = new ArrayList<>();

    public final VersionInfo versionInfo;

    public Bibliography bibliography;

    public Msq() {
        this(new VersionInfo(Integer.toString(UiVersion.CONSOLE_VERSION)), new Bibliography());
    }

    Msq(VersionInfo versionInfo, Bibliography bibliography) {
        this.versionInfo = versionInfo;
        this.bibliography = bibliography;
    }

    static {
        log.info("java=" + System.getProperty("java.version"));
    }

    /**
     * @see #asImage
     */
    @NotNull
    public static Msq valueOf(ConfigurationImage image, int totalConfigSize, String tsSignature, IniFileModel ini) {
        Objects.requireNonNull(image, "image valueOf");
        Msq tune = create(totalConfigSize, tsSignature);
        for (String key : ini.getAllIniFields().keySet())
            tune.loadConstant(ini, key, image);
        return tune;
    }

    @NotNull
    public static Msq valueOf(Map<Integer, ConfigurationImage> images, String tsSignature, IniFileModel ini) {
        Msq tune = new Msq();
        tune.versionInfo.setSignature(tsSignature);
        tune.page.add(new Page(null, null));

        int pageCount = 0;
        for (int pageIndex = 0; pageIndex < ini.getMetaInfo().getnPages(); pageIndex++) {
            int pageIdentifier = ini.getMetaInfo().getPageIdentifier(pageIndex);
            ConfigurationImage image = images.get(pageIdentifier);
            if (image == null) {
                continue;
            }
            Page outputPage = new Page(pageIndex, image.getSize());
            tune.page.add(outputPage);
            Collection<IniField> fields = pageIdentifier == 0
                ? ini.getAllIniFields().values()
                : ini.getSecondaryIniFields().values();
            for (IniField field : fields) {
                if (field.getPageIndex() == pageIdentifier) {
                    tune.loadConstant(field, image, outputPage);
                }
            }
            pageCount++;
        }
        tune.versionInfo.setPageCount(pageCount);
        return tune;
    }

    @NotNull
    public static Msq create(int totalConfigSize, String tsSignature) {
        Msq tune = new Msq();
        tune.versionInfo.setSignature(tsSignature);
        // TODO: document what on earth is this null/null page about?!
        tune.page.add(new Page(null, null));
        tune.page.add(new Page(0, totalConfigSize));
        return tune;
    }

    /**
     * @see #valueOf for opposite operation
     */
    public ConfigurationImage asImage(IniFileModel instance) {
        Objects.requireNonNull(instance, "ini model");
        // [tag:image_byte_order] the image is uploaded to the controller as is
        ConfigurationImage ci = new ConfigurationImage(instance.getMetaInfo().getPageSize(0), instance.getByteOrder());

        Page page = findPage();
        if (page == null) {
            return ci;
        }
        SavedTuneValues savedValues = new SavedTuneValues(this, instance);
        for (Constant constant : page.constant) {
            if (constant.getName().startsWith("UNALLOCATED_SPACE")) {
                continue;
            }
            IniField field = instance.getAllIniFields().get(constant.getName());
            if (field == null) {
                log.info("asImage: skipping unknown field " + constant.getName());
                continue;
            }
            log.debug("Setting " + field);
            writeConstant(instance, savedValues, field, ci, constant);
        }
        return ci;
    }

    /**
     * Applies constants from this MSQ onto an existing image instead of a blank one.
     * Fields present in the MSQ but absent from {@code instance} are skipped.
     * Fields present in {@code base} but absent from the MSQ retain their current value.
     * This is preferable to {@link #asImage} when loading into a live ECU because it
     * preserves the correct image size and handles firmware-version differences gracefully.
     */
    public ConfigurationImage applyOnto(ConfigurationImage base, IniFileModel instance) {
        Objects.requireNonNull(instance, "ini model");
        ConfigurationImage ci = base.clone();
        Page page = findPage();
        if (page == null) {
            return ci;
        }
        SavedTuneValues savedValues = new SavedTuneValues(this, instance);
        for (Constant constant : page.constant) {
            if (constant.getName().startsWith("UNALLOCATED_SPACE")) continue;
            IniField field = instance.getAllIniFields().get(constant.getName());
            if (field == null) {
                log.info("applyOnto: skipping unknown field " + constant.getName());
                continue;
            }
            try {
                writeConstant(instance, savedValues, field, ci, constant);
            } catch (IllegalArgumentException e) {
                log.info("applyOnto: skipping incompatible value for " + constant.getName() + ": " + e.getMessage());
            }
        }
        return ci;
    }

    private void writeConstant(IniFileModel ini, SavedTuneValues savedValues, IniField field,
                               ConfigurationImage image, Constant constant) {
        if (ini.getPcVariableNames().contains(field.getName())) {
            return; // PC selectors contribute to conversion but have no image storage.
        }
        if (SavedTuneValues.hasSavedDisplayUnits(constant, field)) {
            if (field instanceof ArrayIniField && ((ArrayIniField) field).getScaleExpression() != null) {
                checkTableUnits(ini, savedValues, field, constant);
            }
            constant = savedValues.toBaseUnits(constant, field);
        } else {
            field = resolveSerializationField(ini, savedValues, field, constant);
        }
        ConfigurationImageGetterSetter2.setValue(field, image, constant);
    }

    /** Resolve TS display scaling without reinterpreting the base values written by {@link #valueOf}. */
    public IniField resolveSerializationField(IniFileModel ini, IniField field, Constant constant) {
        return resolveSerializationField(ini, new SavedTuneValues(this, ini), field, constant);
    }

    private static IniField resolveSerializationField(IniFileModel ini, SavedTuneValues savedValues, IniField field, Constant constant) {
        if (!(field instanceof ArrayIniField) || field instanceof PcVariableArrayIniField) {
            return field;
        }
        ArrayIniField array = (ArrayIniField) field;
        String units = constant.getUnits();
        if (array.getScaleExpression() == null || units == null || units.isEmpty()
                || (Objects.equals(units, field.getUnits()) && Objects.equals(constant.getDigits(), field.getDigits()))) {
            // shortcut: identical metadata denotes Console base values; add producer metadata if another writer uses display values with it.
            return field;
        }
        checkTableUnits(ini, savedValues, field, constant);
        Double scale = ExpressionEvaluator.tryEvaluateWithContext(array.getScaleExpression(),
            savedValues.variables(array.getScaleExpression()));
        if (scale == null || !Double.isFinite(scale) || scale == 0) {
            throw new IllegalArgumentException("cannot resolve table scale");
        }
        Double translate = array.getTranslateExpression() == null ? Double.valueOf(array.getTranslate())
            : ExpressionEvaluator.tryEvaluateWithContext(array.getTranslateExpression(),
                savedValues.variables(array.getTranslateExpression()));
        // shortcut: array serialization has no translation support; implement it before accepting translated display values.
        if (translate == null || translate != 0) {
            throw new IllegalArgumentException("unsupported table translation");
        }
        ArrayIniField resolved = new ArrayIniField(array.getName(), array.getOffset(), array.getType(),
            array.getCols(), array.getRows(), array.getUnits(), scale, array.getMin(), array.getMax(),
            array.getDigits(), array.getScaleExpression(), array.getTranslate(), array.getTranslateExpression());
        resolved.setPageIndex(array.getPageIndex());
        return resolved;
    }

    private static void checkTableUnits(IniFileModel ini, SavedTuneValues savedValues, IniField field, Constant constant) {
        String source = TsStringFunction.resolveWithVariables(constant.getUnits(), ini, null, savedValues::variables);
        String target = TsStringFunction.resolveWithVariables(field.getUnits(), ini, null, savedValues::variables);
        // Older INIs can omit a display-label dependency even though the numeric scale is known.
        if (source == null || target == null) {
            if (SavedTuneValues.hasSavedDisplayUnits(constant, field)) {
                return;
            }
        } else if (source.equalsIgnoreCase(target)) {
            return;
        }
        throw new IllegalArgumentException(field.getName() + ": units do not match (" + source + " vs " + target + ")");
    }

    public static Msq readTune(String fileName) throws JAXBException {
        return XmlUtil.readModel(Msq.class, new File(fileName));
    }

    public void writeXmlFile(String outputXmlFileName) throws JAXBException, IOException {
        Objects.requireNonNull(versionInfo, "versionInfo");
        versionInfo.validate();
        Page page = findPage();
        if (page.constant.isEmpty())
            throw new IllegalStateException("Empty Msq file " + page);
        XmlUtil.writeXml(this, Msq.class, outputXmlFileName);
    }

    public void loadConstant(IniFileModel ini, String key, ConfigurationImage image) {
        IniField field = ini.getAllIniFields().get(key);
        loadConstant(field, image, findPage());
    }

    private void loadConstant(IniField field, ConfigurationImage image, Page page) {
        boolean lua = field instanceof StringIniField && "luaScript".equalsIgnoreCase(field.getName());
        String value = lua ? getLuaScript(image, (StringIniField) field)
            : ConfigurationImageGetterSetter.getStringValue(field, image);
        if (page == null) {
            log.error("Msq: No page");
            return;
        }
        if (value.isEmpty() && !lua) {
            log.debug("Skipping " + field.getName());
            return;
        }
        Constant constant = new Constant(field.getName(), field.getUnits(), value, field.getDigits());
        page.constant.add(constant);
        if (field instanceof ArrayIniField) {
            ArrayIniField arrayIniField = (ArrayIniField) field;
            constant.setCols(Integer.toString(arrayIniField.getCols()));
            constant.setRows(Integer.toString(arrayIniField.getRows()));
        }
    }

    private static String getLuaScript(ConfigurationImage image, StringIniField field) {
        StringBuilder value = new StringBuilder();
        byte[] content = image.getContent();
        for (int i = 0; i < field.getSize(); i++) {
            int character = content[field.getOffset() + i] & 0xff;
            if (character == 0) {
                return value.toString();
            }
            if (character > 0x7f) {
                throw new IllegalArgumentException("Lua script must contain only ASCII bytes");
            }
            value.append((char) character);
        }
        throw new IllegalArgumentException("Lua script is not NUL-terminated");
    }

    public Page findPage() {
        for (Page p : page) {
            Integer size = p.getSize();
            if (size == null)
                continue;
            return p;
        }
        return null;
    }

    @XmlElement
    public Settings getSettings() {
        return new Settings();
    }

    @XmlElement
    public UserComments getUserComments() {
        return new UserComments();
    }

    public VersionInfo getVersionInfo() {
        return versionInfo;
    }

    public Map<String, Constant> getConstantsAsMap() {
        Map<String, Constant> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Page p : page) {
            if (p.getSize() != null) {
                result.putAll(p.getConstantsAsMap());
            }
        }
        return result;
    }
}
