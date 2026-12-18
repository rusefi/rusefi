package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.MsqFactory;

import java.util.*;

/** Pure plan for carrying offline edits onto a newly connected ECU snapshot. */
final class TuneReconnectPlan {
    final TuneLoadPlan review;
    final Map<Integer, ConfigurationImage> burnBaseline;
    final boolean differentDevice;
    final Set<TuneLoadPlan.Change> conflicts = new HashSet<>();
    final List<String> notices = new ArrayList<>();

    private TuneReconnectPlan(TuneLoadPlan review, Map<Integer, ConfigurationImage> burnBaseline, boolean differentDevice) {
        this.review = review;
        this.burnBaseline = burnBaseline;
        this.differentDevice = differentDevice;
        notices.addAll(review.warnings());
    }

    static TuneReconnectPlan create(IniFileModel sourceIni, Map<Integer, ConfigurationImage> baseline,
                                    Map<Integer, ConfigurationImage> edited, IniFileModel targetIni,
                                    Map<Integer, ConfigurationImage> ecuRam, Map<Integer, ConfigurationImage> previousRam,
                                    List<String> initialWarnings, boolean differentDevice) {
        List<String> warnings = new ArrayList<>(initialWarnings);
        if (differentDevice || !sameDeviceWhenKnown(sourceIni, baseline.get(0), targetIni, ecuRam.get(0))) {
            warnings.add("A different ECU is connected. Keep Local to save the previous tune before switching.");
            return new TuneReconnectPlan(TuneLoadPlan.create(targetIni, ecuRam, ecuRam, warnings), ecuRam, true);
        }
        boolean sameLayout = sourceIni != null && sourceIni.getSignature() != null
            && sourceIni.getSignature().equals(targetIni.getSignature());
        Map<Integer, ConfigurationImage> before = new LinkedHashMap<>();
        Map<Integer, ConfigurationImage> after = new LinkedHashMap<>();
        if (sourceIni == null) {
            warnings.add("Cannot compare offline edits: source INI is unavailable.");
        } else {
            Set<Integer> pages = new TreeSet<>(baseline.keySet());
            pages.addAll(edited.keySet());
            for (int page : pages) {
                ConfigurationImage old = baseline.get(page);
                ConfigurationImage next = edited.get(page);
                if (!compatible(old, next)) {
                    warnings.add("Cannot compare local edits on page " + page + ": baseline or edited layout is unavailable.");
                } else if (!sameLayout || compatible(old, ecuRam.get(page))) {
                    before.put(page, old);
                    after.put(page, next);
                } else if (!Arrays.equals(old.getContent(), next.getContent())
                        || previousRam.containsKey(page) && !Arrays.equals(old.getContent(), previousRam.get(page).getContent())) {
                    warnings.add("Cannot migrate page " + page + ": the connected ECU page is unavailable or a different size.");
                }
            }
        }
        TuneLoadPlan edits = sameLayout ? TuneLoadPlan.create(sourceIni, before, after, List.of())
            : migrate(sourceIni, before, after, targetIni, ecuRam, warnings);
        warnings.addAll(edits.warnings());
        if (sameLayout) {
            Map<Integer, ConfigurationImage> covered = edits.select(Set.copyOf(edits.changes()));
            after.forEach((page, image) -> {
                if (!Arrays.equals(covered.get(page).getContent(), image.getContent())) {
                    warnings.add("Some local changes on page " + page + " have no reviewable INI setting.");
                }
            });
        }
        Map<Integer, ConfigurationImage> desired = ecuRam;
        Map<Integer, ConfigurationImage> burn = ecuRam;
        if (sameLayout) {
            Map<Integer, ConfigurationImage> acknowledged = new LinkedHashMap<>();
            previousRam.forEach((page, image) -> {
                if (compatible(image, before.get(page))) {
                    acknowledged.put(page, image);
                }
            });
            // A write can survive a lost acknowledgement. Keep only the matching local values
            // against the old baseline; Discard must not undo unrelated changes made on the ECU.
            burn = TuneLoadPlan.create(sourceIni, acknowledged, before, List.of()).selectMatching(ecuRam);
            burn = TuneLoadPlan.create(sourceIni, after, before, List.of()).selectMatching(burn);
            desired = TuneLoadPlan.create(sourceIni, acknowledged, after, List.of()).selectMatching(ecuRam);
        }
        Map<Integer, ConfigurationImage> candidate = edits.select(Set.copyOf(edits.changes()), desired);
        TuneReconnectPlan plan = new TuneReconnectPlan(TuneLoadPlan.create(targetIni, ecuRam, candidate, warnings), burn, false);
        // A clean overlay can replace either the original value or our own previous RAM write.
        // A third value at the same cell/bit needs an explicit choice for the whole linked group.
        Map<Integer, ConfigurationImage> clean = edits.selectMatching(desired);
        for (TuneLoadPlan.Change change : plan.review.changes()) {
            if (change.differsBetween(clean, candidate)) {
                plan.conflicts.add(change);
                plan.notices.add(change.label() + ": both Tuner and the ECU changed the same value. "
                    + change.originalValueHint(edits));
            }
        }
        if (sameLayout) {
            targetIni.getTables().values().forEach(table -> {
                if (axisMoved(targetIni, table.getXBinsConstant(), before, after, ecuRam)
                        || axisMoved(targetIni, table.getYBinsConstant(), before, after, ecuRam)) {
                    for (TuneLoadPlan.Change change : plan.review.changes()) {
                        if (change.includes(table.getZBinsConstant())) {
                            plan.conflicts.add(change);
                            plan.notices.add(change.label() + ": ECU axis breakpoints changed. Check the cell positions.");
                        }
                    }
                }
            });
        } else {
            plan.notices.add("Firmware changed. Check the migrated values and table axes before applying.");
            plan.conflicts.addAll(plan.review.changes());
        }
        return plan;
    }

    private static boolean axisMoved(IniFileModel ini, String name, Map<Integer, ConfigurationImage> before,
                                     Map<Integer, ConfigurationImage> after, Map<Integer, ConfigurationImage> ram) {
        IniField axis = name == null ? null : ini.findIniField(name).orElse(null);
        if (axis == null) {
            return false;
        }
        int page = axis.getPageIndex();
        return UnburnedChanges.onPage(before.get(page), ram.get(page), page).isChanged(axis)
            && UnburnedChanges.onPage(after.get(page), ram.get(page), page).isChanged(axis);
    }

    static Set<Integer> changedSecondaryPages(IniFileModel source, Map<Integer, ConfigurationImage> before,
            Map<Integer, ConfigurationImage> after, IniFileModel target) {
        Set<Integer> pages = new TreeSet<>();
        if (source != null) {
            Set<String> changed = new HashSet<>();
            for (IniField change : changedFields(source, before, after)) {
                changed.add(change.getName());
                target.findIniField(change.getName()).ifPresent(field -> pages.add(field.getPageIndex()));
            }
            // A table can refer to breakpoints on a separate page.
            target.getTables().values().forEach(table -> {
                if (changed.contains(table.getZBinsConstant())) {
                    for (String name : Arrays.asList(table.getXBinsConstant(), table.getYBinsConstant())) {
                        if (name != null) {
                            target.findIniField(name).ifPresent(field -> pages.add(field.getPageIndex()));
                        }
                    }
                }
            });
        }
        pages.remove(0);
        return pages;
    }

    private static TuneLoadPlan migrate(IniFileModel source, Map<Integer, ConfigurationImage> before,
            Map<Integer, ConfigurationImage> after, IniFileModel target, Map<Integer, ConfigurationImage> ram,
            List<String> warnings) {
        Map<Integer, ConfigurationImage> oldTarget = copy(ram);
        Map<Integer, ConfigurationImage> newTarget = copy(ram);
        if (source != null) {
            try {
                Map<String, Constant> oldValues = MsqFactory.valueOf(before, source).getConstantsAsMap();
                Map<String, Constant> newValues = MsqFactory.valueOf(after, source).getConstantsAsMap();
                for (IniField change : changedFields(source, before, after)) {
                    String name = change.getName();
                    IniField field = target.findIniField(name).orElse(null);
                    if (field == null || target.getPcVariableNames().contains(name)) {
                        warnings.add("Cannot migrate " + name + ": the connected ECU has no matching setting.");
                        continue;
                    }
                    int page = field.getPageIndex();
                    if (!ram.containsKey(page) || !oldValues.containsKey(name) || !newValues.containsKey(name)) {
                        warnings.add("Cannot migrate " + name + ": the tune value or ECU page is unavailable.");
                        continue;
                    }
                    try {
                        ConfigurationImage oldPage = oldTarget.get(page).clone();
                        ConfigurationImage newPage = newTarget.get(page).clone();
                        TuneLoadPreparation.applyTuneConstant(newValues.get(name), field, newPage);
                        if (field instanceof ArrayIniField) {
                            // Only arrays need the old value to isolate the edited cells. A valid
                            // new enum selection can replace a choice removed by the new firmware.
                            TuneLoadPreparation.applyTuneConstant(oldValues.get(name), field, oldPage);
                            if (changedCount(field, oldPage, newPage) < changedCount(change,
                                    before.get(change.getPageIndex()), after.get(change.getPageIndex()))) {
                                warnings.add("Some edits to " + name + " cannot be represented in the connected ECU’s format.");
                            }
                        }
                        oldTarget.put(page, oldPage);
                        newTarget.put(page, newPage);
                    } catch (RuntimeException ex) {
                        warnings.add("Cannot migrate " + name + ": " + ex.getMessage());
                    }
                }
            } catch (RuntimeException ex) {
                warnings.add("Cannot compare local edits: " + ex.getMessage());
            }
        }
        // Compare in the target layout first so unchanged cells in a migrated table stay as they are in RAM.
        return TuneLoadPlan.create(target, oldTarget, newTarget, List.of());
    }

    private static List<IniField> changedFields(IniFileModel ini, Map<Integer, ConfigurationImage> before,
                                                Map<Integer, ConfigurationImage> after) {
        List<IniField> fields = new ArrayList<>(ini.getAllIniFields().values());
        fields.addAll(ini.getSecondaryIniFields().values());
        fields.removeIf(field -> ini.getPcVariableNames().contains(field.getName())
            || !UnburnedChanges.onPage(after.get(field.getPageIndex()), before.get(field.getPageIndex()),
                field.getPageIndex()).isChanged(field));
        return fields;
    }

    private static int changedCount(IniField field, ConfigurationImage before, ConfigurationImage after) {
        UnburnedChanges changes = UnburnedChanges.onPage(after, before, field.getPageIndex());
        return field instanceof ArrayIniField ? changes.countChangedCells((ArrayIniField) field)
            : changes.isChanged(field) ? 1 : 0;
    }

    private static boolean sameDeviceWhenKnown(IniFileModel source, ConfigurationImage previous,
                                               IniFileModel target, ConfigurationImage current) {
        if (source != null && previous != null && current != null) {
            for (String name : List.of("device_uid1", "device_uid2", "device_uid3")) {
                IniField oldWord = source.getAllIniFields().get(name);
                IniField newWord = target.getAllIniFields().get(name);
                if (oldWord != null && newWord != null && !Arrays.equals(
                        previous.getRange(oldWord.getOffset(), oldWord.getSize()),
                        current.getRange(newWord.getOffset(), newWord.getSize()))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean compatible(ConfigurationImage a, ConfigurationImage b) {
        return a != null && b != null && a.getSize() == b.getSize() && a.getByteOrder() == b.getByteOrder();
    }

    private static Map<Integer, ConfigurationImage> copy(Map<Integer, ConfigurationImage> pages) {
        Map<Integer, ConfigurationImage> result = new LinkedHashMap<>();
        pages.forEach((page, image) -> result.put(page, image.clone()));
        return result;
    }
}
