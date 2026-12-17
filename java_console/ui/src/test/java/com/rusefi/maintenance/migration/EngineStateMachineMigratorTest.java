package com.rusefi.maintenance.migration;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.rusefi.maintenance.TestCallbacks;
import com.rusefi.maintenance.TestTuneMigrationContext;
import com.rusefi.maintenance.migration.migrators.ComposedTuneMigrator;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.Msq;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static com.rusefi.config.FieldType.INT;
import static com.rusefi.config.FieldType.UINT8;
import static javax.management.ObjectName.quote;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// [tag:engine_state_machine_migration] Exercise the full pipeline: the specialized migrator
// has to win over the same-name restore done by DefaultTuneMigrator.
public class EngineStateMachineMigratorTest {
    private static final String OVERRIDE_REASON = "had no effect while the engine state machine was disabled";
    private static final String SM = "useEngineStateMachine";
    private static final String STFT = "stateBasedStft";
    private static final String WOT = "wotEnrichmentEnabled";
    private static final String CUT = "coastingFuelCutEnabled";
    private static final String MODE = "dfcoFuelCutMode";

    @Test
    void dormantFeaturesStayOff() {
        TestTuneMigrationContext context = migrate(
            tune("disabled", "enabled", "enabled", "enabled", "Both"), false);

        assertEquals("disabled", result(context, STFT));
        assertEquals("disabled", result(context, WOT));
        assertEquals("enabled", result(context, CUT));
        assertEquals("Overrun", result(context, MODE));
        assertTrue(context.getTestCallbacks().getContent().contains(
            "Setting `stateBasedStft` to `disabled`"));
    }

    @Test
    void decelOnlyCutNeverWorkedAndStaysOff() {
        TestTuneMigrationContext context = migrate(
            tune("disabled", "disabled", "disabled", "enabled", "Decel"), false);

        assertEquals("disabled", result(context, CUT));
        // The selected mode is kept for whoever turns the cut back on.
        assertEquals("Decel", result(context, MODE));
    }

    @Test
    void overrunCutIsPreserved() {
        TestTuneMigrationContext context = migrate(
            tune("disabled", "disabled", "disabled", "enabled", "Overrun"), false);

        assertEquals("disabled", result(context, STFT));
        assertEquals("disabled", result(context, WOT));
        assertEquals("enabled", result(context, CUT));
        assertEquals("Overrun", result(context, MODE));
        assertFalse(context.getTestCallbacks().getContent().contains(OVERRIDE_REASON));
    }

    @Test
    void enabledStateMachineKeepsItsFeatures() {
        for (String mode : new String[]{"Overrun", "Decel", "Both"}) {
            TestTuneMigrationContext context = migrate(
                tune("enabled", "enabled", "enabled", "enabled", mode), false);

            assertEquals("enabled", result(context, STFT));
            assertEquals("enabled", result(context, WOT));
            assertEquals("enabled", result(context, CUT));
            assertEquals(mode, result(context, MODE));
            assertFalse(context.getTestCallbacks().getContent().contains(OVERRIDE_REASON));
        }
    }

    @Test
    void firmwareWhichStillHasTheSettingIsLeftAlone() {
        TestTuneMigrationContext context = migrate(
            tune("disabled", "enabled", "enabled", "enabled", "Both"), true);

        assertEquals("disabled", result(context, SM));
        assertEquals("enabled", result(context, STFT));
        assertEquals("enabled", result(context, WOT));
        assertEquals("Both", result(context, MODE));
    }

    @Test
    void tuneWithoutTheOldSettingIsLeftAlone() {
        Map<String, String> previous = tune("disabled", "enabled", "enabled", "enabled", "Both");
        previous.remove(SM);
        TestTuneMigrationContext context = migrate(previous, false);

        assertEquals("enabled", result(context, STFT));
        assertEquals("enabled", result(context, WOT));
        assertEquals("Both", result(context, MODE));
    }

    private static Map<String, String> tune(String sm, String stft, String wot, String cut, String mode) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put(SM, sm);
        result.put(STFT, stft);
        result.put(WOT, wot);
        result.put(CUT, cut);
        result.put(MODE, mode);
        return result;
    }

    /** Migrates onto a tune with firmware defaults. */
    private static TestTuneMigrationContext migrate(Map<String, String> previous, boolean updatedHasSetting) {
        Map<String, String> updated = tune("disabled", "disabled", "disabled", "disabled", "Overrun");
        if (!updatedHasSetting) {
            updated.remove(SM);
        }
        TestTuneMigrationContext context = new TestTuneMigrationContext(
            msq(previous), ini(previous), msq(updated), ini(updated), new TestCallbacks());
        ComposedTuneMigrator.INSTANCE.migrateTune(context);
        return context;
    }

    /** The value the updated ECU ends up with. */
    private static String result(TestTuneMigrationContext context, String name) {
        Constant migrated = context.getMigratedValue(name);
        Constant value = migrated != null ? migrated : context.getUpdatedTune().getConstantsAsMap().get(name);
        return value.getValue().replace("\"", "");
    }

    private static Msq msq(Map<String, String> values) {
        Map<String, Constant> constants = new LinkedHashMap<>();
        values.forEach((name, value) -> constants.put(name, new Constant(name, null, quote(value), null)));
        Msq msq = mock(Msq.class);
        when(msq.getConstantsAsMap()).thenReturn(constants);
        return msq;
    }

    private static IniFileModel ini(Map<String, String> values) {
        Map<String, IniField> fields = new LinkedHashMap<>();
        for (String name : values.keySet()) {
            fields.put(name, MODE.equals(name)
                ? new EnumIniField(name, 8, UINT8, labels("Overrun", "Decel", "Both", "INVALID"), 0, 1)
                : new EnumIniField(name, 0, INT, labels("disabled", "enabled"), fields.size(), 0));
        }
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getAllIniFields()).thenReturn(fields);
        when(ini.findIniField(anyString())).thenAnswer(
            call -> Optional.ofNullable(fields.get(call.<String>getArgument(0))));
        return ini;
    }

    private static EnumIniField.EnumKeyValueMap labels(String... values) {
        Map<Integer, String> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i++) {
            result.put(i, values[i]);
        }
        return new EnumIniField.EnumKeyValueMap(result);
    }
}
