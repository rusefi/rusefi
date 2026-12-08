package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

public class TriggerPaneTest {
    @Test
    public void testTriggerImageChannelsAndCamFallback() throws IniParsingException {
        assertNotNull(TriggerPaneTest.class.getResource("/triggers.txt"));

        IniFileModel model = createTriggerTypeModel();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[100]);
        TriggerImageHelper helper = new TriggerImageHelper();

        image.getContent()[0] = 1; // TT_FORD_ASPIRE has two channels
        helper.updateTriggerImage(model, image, TriggerImageHelper.Channel.PRIMARY);
        assertTrue(helper.getPanel().getComponent(0) instanceof JPanel);
        helper.updateTriggerImage(model, image, TriggerImageHelper.Channel.SECONDARY);
        assertTrue(helper.getPanel().getComponent(0) instanceof JPanel);

        image.getContent()[1] = 9; // VVT_NISSAN_VQ maps to TT_VVT_NISSAN_VQ35
        helper.updateVvtTriggerImage(model, image);
        JPanel previews = (JPanel) helper.getPanel().getComponent(0);
        assertEquals(1, previews.getComponentCount());

        image.getContent()[0] = 2; // TT_DODGE_NEON_1995 has only a primary channel
        helper.updateTriggerImage(model, image, TriggerImageHelper.Channel.SECONDARY);
        Component fallback = helper.getPanel().getComponent(0);
        assertTrue(fallback instanceof JLabel);
        assertEquals("No cam wheel for this trigger", ((JLabel) fallback).getText());
    }

    private static IniFileModel createTriggerTypeModel() throws IniParsingException {
        String ini = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "trigger_type = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n" +
            "vvtMode1 = scalar, U08, 1, \"\", 1, 0, 0, 32, 0\n" +
            "vvtMode2 = scalar, U08, 2, \"\", 1, 0, 0, 32, 0\n";
        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(ini.getBytes()));
        return IniFileReaderUtil.readIniFile(lines, "trigger-test.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));
    }

    @Test
    public void testPrimaryTriggerPanelDetection() throws IniParsingException {
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "trigger_type = bits, U08, 0, [0:3], \"TT_TOOTHED_WHEEL_60_2\", \"TT_TOOTHED_WHEEL_36_1\", \"Skipped\", \"Other\"\n" +
            "field1 = scalar, F32, 4, \"unit\", 1, 0, 0, 100, 1\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = trigger_primary, \"Primary Trigger\"\n" +
            "\t\tfield = \"Trigger Type\", trigger_type\n" +
            "\t\tfield = \"Field 1\", field1\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));

        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[100]);
        // trigger_type is at offset 0, value 8 is "TT_TOOTHED_WHEEL_60_2"
        ci.getContent()[0] = 8;

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("trigger_primary", model, ci);

        JPanel content = widget.getContentPane();

        JPanel panelWidget = findPanelByName(content, "Primary Trigger");

        assertNotNull(panelWidget, "Should find a panel widget named 'Primary Trigger'");
        assertTrue(hasEastPanel(panelWidget), "Should find a trigger preview beside the Primary Trigger fields");

        // Verify image panel exists in east panel
        JPanel eastPanel = getEastPanel(panelWidget);
        assertNotNull(eastPanel);
        assertEquals(1, eastPanel.getComponentCount(), "East panel should contain trigger image panel");
        JPanel triggerImagePanel = (JPanel) eastPanel.getComponent(0);
        assertTrue(triggerImagePanel.getComponentCount() > 0, "Trigger image panel should contain the wheel");
        assertTrue(hasLabel(content, "Trigger Type"), "Trigger configuration fields should remain editable beside the wheel");
    }

    private JPanel getEastPanel(JPanel panelWidget) {
        panelWidget = CalibrationDialogWidget.panelBody(panelWidget);
        if (panelWidget.getLayout() instanceof BorderLayout) {
            Component east = ((BorderLayout) panelWidget.getLayout()).getLayoutComponent(BorderLayout.EAST);
            if (east instanceof JPanel) {
                return (JPanel) east;
            }
        }
        return null;
    }

    @Test
    public void testSubPanelDetection() throws IniParsingException {
        // Test with sub-panel
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = trigger_primary, \"Sub Panel\"\n" +
            "\t\tfield = \"Field 1\", field1\n" +
            "\tdialog = mainDialog, \"Main Dialog\"\n" +
            "\t\tpanel = trigger_primary\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test2.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("mainDialog", model, null);

        JPanel content = widget.getContentPane();
        JPanel panelWidget = null;
        for (Component c : content.getComponents()) {
            if (c instanceof JPanel && "Sub Panel".equals(c.getName())) {
                panelWidget = (JPanel) c;
                break;
            }
        }
        assertNotNull(panelWidget, "Should find a sub-panel named 'Sub Panel'");
        // [tag:trigger_wheel_panel] the wheel sits on top of the settings, not in a strip beside them
        assertFalse(hasEastPanel(panelWidget), "no preview strip squeezes the settings");
        assertNotNull(wheelPreview(panelWidget), "the crank wheel is on top of the panel");
    }

    /** A trigger panel with "About this section" keeps its preview: it goes into the body below the header. */
    @Test
    public void triggerPanelWithTopicHelpKeepsItsPreview() throws IniParsingException {
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "trigger_type = scalar, U08, 3, \"\", 1, 0, 0, 255, 0\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = trigger_primary, \"Primary Trigger\"\n" +
            "\t\ttopicHelp = \"https://wiki.rusefi.com/Trigger\"\n" +
            "\t\tfield = \"Trigger type\", trigger_type\n" +
            "\tdialog = triggerConfiguration, \"\", xAxis\n" +
            "\t\tpanel = trigger_primary\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test3.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("triggerConfiguration", model, ConfigurationImageTestHelper.newLittleEndian(new byte[100]));

        JPanel primaryPanel = findPanelByName(widget.getContentPane(), "Primary Trigger");
        assertNotNull(primaryPanel);
        assertNotNull(findByName(primaryPanel, "topicHelpButton"), "the panel has topic help");
        assertNotNull(wheelPreview(primaryPanel), "Should find a crank preview on top of the Primary Trigger fields");
    }

    private static Component findByName(Container container, String name) {
        for (Component c : container.getComponents()) {
            if (name.equals(c.getName())) {
                return c;
            }
            if (c instanceof Container) {
                Component found = findByName((Container) c, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    public void testCamInputsPanelDetection() throws IniParsingException {
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
            "trigger_type = scalar, U08, 3, \"\", 1, 0, 0, 255, 0\n" +
            "vvtMode1 = scalar, U08, 4, \"\", 1, 0, 0, 32, 0\n" +
            "vvtMode2 = scalar, U08, 5, \"\", 1, 0, 0, 32, 0\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = trigger_primary, \"Primary Trigger\"\n" +
            "\t\tfield = \"Trigger type\", trigger_type\n" +
            "\tdialog = trigger_cams, \"Cam Inputs\"\n" +
            "\t\tfield = \"Cam mode\", vvtMode1\n" +
            "\t\tfield = \"Exhaust cam mode\", vvtMode2\n" +
            "\t\tfield = \"Field 1\", field1\n" +
            "\tdialog = triggerConfiguration, \"\", xAxis\n" +
            "\t\tpanel = trigger_primary\n" +
            "\t\tpanel = trigger_cams\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[100]);
        image.getContent()[3] = 1; // TT_FORD_ASPIRE
        image.getContent()[4] = 9; // VVT_NISSAN_VQ
        image.getContent()[5] = 8; // VVT_BARRA_3_PLUS_1

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("triggerConfiguration", model, image);

        JPanel content = widget.getContentPane();
        JPanel primaryPanel = findPanelByName(content, "Primary Trigger");
        JPanel panelWidget = findPanelByName(content, "Cam Inputs");

        assertNotNull(primaryPanel, "Should find a panel widget named 'Primary Trigger'");
        assertFalse(hasEastPanel(primaryPanel), "no preview strip squeezes the Primary Trigger fields");
        JPanel primaryImagePanel = wheelPreview(primaryPanel);
        assertEquals(1, primaryImagePanel.getComponentCount(), "Primary Trigger should retain its crank wheel");
        assertNotNull(panelWidget, "Should find a panel widget named 'Cam Inputs'");
        assertFalse(hasEastPanel(panelWidget), "no preview strip squeezes the Cam Inputs fields");
        JPanel triggerImagePanel = wheelPreview(panelWidget);
        JPanel previews = (JPanel) triggerImagePanel.getComponent(0);
        assertEquals(2, previews.getComponentCount(), "Both active cam modes should render a wheel");
        assertEquals(1, ((GridLayout) previews.getLayout()).getRows(), "the cam wheels sit side by side");
    }

    /**
     * [tag:trigger_wheel_panel] The Trigger page holds two panels side by side, each with its wheel
     * on top of its settings; they share the window's width and have a divider between them.
     */
    @Test
    public void triggerPageShowsEachWheelOnTopOfItsSettings() throws IniParsingException {
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "trigger_type = scalar, U08, 3, \"\", 1, 0, 0, 255, 0\n" +
            "vvtMode1 = scalar, U08, 4, \"\", 1, 0, 0, 32, 0\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = trigger_primary, \"Primary Trigger\"\n" +
            "\t\tfield = \"Trigger type\", trigger_type\n" +
            "\tdialog = trigger_cams, \"Cam Inputs\"\n" +
            "\t\tfield = \"Cam mode\", vvtMode1\n" +
            "\tdialog = triggerConfiguration, \"\", xAxis\n" +
            "\t\tpanel = trigger_primary\n" +
            "\t\tpanel = trigger_cams\n";
        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test4.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("triggerConfiguration", model, ConfigurationImageTestHelper.newLittleEndian(new byte[100]));

        JPanel primary = (JPanel) findByName(widget.getContentPane(), "Primary Trigger");
        JPanel cams = (JPanel) findByName(widget.getContentPane(), "Cam Inputs");
        assertNotNull(wheelPreview(primary));
        assertNotNull(wheelPreview(cams));
        Container row = primary.getParent();
        assertEquals(java.util.Arrays.asList(primary, cams), panelsIn(row), "two panels, nothing else");
        assertTrue(FillHeight.grows(primary), "the panels share the window's width");
        assertTrue(FillHeight.grows(cams));
        boolean dividers = false;
        for (Component c : row.getComponents()) {
            dividers |= c instanceof PanelDivider;
        }
        assertTrue(dividers, "the panels can be resized");
    }

    private static java.util.List<Component> panelsIn(Container row) {
        java.util.List<Component> panels = new java.util.ArrayList<>();
        for (Component c : row.getComponents()) {
            if (!(c instanceof PanelGap)) {
                panels.add(c);
            }
        }
        return panels;
    }

    /** The wheel picture on top of a trigger panel's settings. */
    private static JPanel wheelPreview(JPanel panel) {
        Component strip = CalibrationDialogWidget.panelBody(panel).getComponent(0);
        assertEquals(CalibrationDialogWidget.TRIGGER_WHEEL, strip.getName(), "the wheel comes first");
        return (JPanel) ((JPanel) strip).getComponent(0);
    }

    private JPanel findPanelByName(JPanel container, String name) {
        if (name.equals(container.getName())) {
            return container;
        }
        for (Component c : container.getComponents()) {
            if (c instanceof JPanel) {
                JPanel jp = (JPanel) c;
                if (name.equals(jp.getName())) {
                    return jp;
                }
            }
            if (c instanceof JScrollPane) {
                Component view = ((JScrollPane) c).getViewport().getView();
                if (view instanceof JPanel) {
                    JPanel result = findPanelByName((JPanel) view, name);
                    if (result != null) return result;
                }
            }
        }
        return null;
    }

    private boolean hasEastPanel(JPanel panelWidget) {
        panelWidget = CalibrationDialogWidget.panelBody(panelWidget);
        if (panelWidget.getLayout() instanceof BorderLayout) {
            Component east = ((BorderLayout) panelWidget.getLayout()).getLayoutComponent(BorderLayout.EAST);
            return east instanceof JPanel;
        }
        return false;
    }

    private boolean hasLabel(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel && text.equals(((JLabel) component).getText())) {
                return true;
            }
            if (component instanceof Container && hasLabel((Container) component, text)) {
                return true;
            }
        }
        return false;
    }
}
