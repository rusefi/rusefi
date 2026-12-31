package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Dimension;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Checks saved filter settings, edit permissions and layout at narrow panel widths. */
class VeSettingsSectionTest {
    @Test
    void reopeningRestoresSettingsWithoutSavingDuringConstruction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            AtomicInteger saves = new AtomicInteger();
            JPanel limits = new JPanel();
            VeSettingsSection section = new VeSettingsSection(settings, saves::incrementAndGet, limits,
                limits::setEnabled, new JLabel());
            assertFalse(section.isOpen());
            assertEquals(0, saves.get());
            section.openAtLimits();
            section.waitForWarm.doClick(0);
            section.readout.setSelectedItem(VeReadoutSmoother.Mode.STRONG);
            assertEquals(3, saves.get());
            JPanel other = new JPanel();
            VeSettingsSection restored = new VeSettingsSection(settings, saves::incrementAndGet, other,
                other::setEnabled, new JLabel());
            assertTrue(restored.isOpen());
            assertFalse(restored.waitForWarm.isSelected());
            assertEquals(VeReadoutSmoother.Mode.STRONG, restored.readout.getSelectedItem());
            assertEquals(3, saves.get());
        });
    }

    @Test
    void unlockingLeavesFixedFiltersDisabledAndHiddenFiltersOutOfTheLayout() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            JPanel limits = new JPanel();
            VeSettingsSection section = new VeSettingsSection(settings, () -> {}, limits, limits::setEnabled, new JLabel());
            VeFilterRow adjustable = VeFilterRowTest.throttle(settings, true);
            VeFilterRow fixed = VeFilterRowTest.throttle(settings, false);
            VeFilterRow hidden = new VeFilterRow(VeAnalyzeFilter.standard("std_Custom"), null, settings, Runnable::run);
            List<VeFilterRow> rows = List.of(adjustable, fixed, hidden);
            section.setFilters(rows);
            assertNull(hidden.name.getParent());
            assertSame(section.filters, adjustable.limit.getParent());
            section.setLocked("Running", rows);
            assertFalse(limits.isEnabled());
            assertFalse(adjustable.limit.isEnabled());
            assertFalse(section.waitForWarm.isEnabled());
            assertTrue(section.readout.isEnabled());
            section.setLocked(null, rows);
            assertTrue(limits.isEnabled());
            assertTrue(adjustable.limit.isEnabled());
            assertFalse(fixed.limit.isEnabled());
            assertTrue(section.waitForWarm.isEnabled());
        });
    }

    @Test
    void narrowSectionStacksLimitsBelowTheFilterBox() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel limits = new JPanel();
            limits.setPreferredSize(new Dimension(320, 100));
            VeSettingsSection section = new VeSettingsSection(new Node(), () -> {}, limits, limits::setEnabled, new JLabel());
            section.setFilters(List.of());
            section.content.setSize(1400, 500);
            section.content.doLayout();
            assertTrue(section.sideBySide());
            assertTrue(limits.getX() > 0);
            section.content.setSize(350, 500);
            section.content.doLayout();
            assertFalse(section.sideBySide());
            assertTrue(limits.getY() > 0);
        });
    }
}
