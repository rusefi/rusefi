package com.rusefi.maintenance.migration.migrators;

import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.rusefi.maintenance.migration.TuneMigrationContext;
import com.rusefi.tune.xml.Constant;

import static javax.management.ObjectName.quote;

/**
 * [tag:engine_state_machine_migration] The engine state machine always runs and has no enable
 * setting. A tune which had it disabled could still have features enabled which depend on it
 * and therefore did nothing. Turn those off so that migration does not change fueling.
 */
public enum EngineStateMachineMigrator implements TuneMigrator {
    INSTANCE;

    private static final String OLD_FIELD = "useEngineStateMachine";
    private static final String FUEL_CUT_MODE = "dfcoFuelCutMode";

    @Override
    public void migrateTune(final TuneMigrationContext context) {
        if (context.isAdditionalIniFieldToIgnore(OLD_FIELD)
            || context.getUpdatedIniFile().findIniField(OLD_FIELD).isPresent()
            || !"disabled".equals(getPreviousLabel(context, OLD_FIELD))) {
            return;
        }

        replace(context, "stateBasedStft", "enabled", "stateBasedStft", "disabled");
        replace(context, "wotEnrichmentEnabled", "enabled", "wotEnrichmentEnabled", "disabled");
        // Only the Overrun half of Both was working.
        replace(context, FUEL_CUT_MODE, "Both", FUEL_CUT_MODE, "Overrun");
        // Decel alone never cut fuel. Overrun would start cutting, so disable the cut itself.
        if ("enabled".equals(getPreviousLabel(context, "coastingFuelCutEnabled"))) {
            replace(context, FUEL_CUT_MODE, "Decel", "coastingFuelCutEnabled", "disabled");
        }
    }

    private static String getPreviousLabel(TuneMigrationContext context, String name) {
        IniField field = context.getPrevIniFile().findIniField(name).orElse(null);
        Constant value = context.getPrevTune().getConstantsAsMap().get(name);
        if (!(field instanceof EnumIniField) || value == null || value.getValue() == null) {
            return null;
        }
        EnumIniField.EnumKeyValueMap labels = ((EnumIniField) field).getEnums();
        return labels.get(labels.indexOf(value.getValue()));
    }

    private static void replace(TuneMigrationContext context, String conditionName, String conditionLabel,
                                String name, String label) {
        if (!conditionLabel.equals(getPreviousLabel(context, conditionName))
            || context.isAdditionalIniFieldToIgnore(name) || context.isFieldAlreadyMigrated(name)) {
            return;
        }
        IniField field = context.getUpdatedIniFile().findIniField(name).orElse(null);
        String value = quote(label);
        if (!(field instanceof EnumIniField) || ((EnumIniField) field).getEnums().indexOf(value) == -1) {
            return;
        }
        context.addMigration(name, new Constant(name, field.getUnits(), value, field.getDigits()));
        context.getCallbacks().logLine(String.format(
            "Setting `%s` to `%s`: `%s` had no effect while the engine state machine was disabled",
            name, label, conditionName));
    }
}
