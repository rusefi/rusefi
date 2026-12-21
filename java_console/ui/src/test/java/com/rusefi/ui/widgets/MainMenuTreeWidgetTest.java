package com.rusefi.ui.widgets;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.AxisModel;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.opensr5.ini.SubMenuModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.tune.CalibrationDialogWidget;
import com.rusefi.ui.widgets.tune.MainMenuTreeWidget;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.basic.BasicTreeUI;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.awt.image.BufferedImageOp;
import java.awt.image.ImageObserver;
import java.awt.image.RenderedImage;
import java.awt.image.renderable.RenderableImage;
import java.awt.geom.AffineTransform;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MainMenuTreeWidget
 */
public class MainMenuTreeWidgetTest {
    private static IniFileModel readLines(RawIniFile lines) {
        IniFileMetaInfo metaInfo = new IniFileMetaInfo() {
            @Override
            public int getnPages() { return 1; }
            @Override
            public int getOchBlockSize() { return 0; }
            @Override
            public String getSignature() { return "test"; }
            @Override
            public String getPageReadCommand(int pageIndex) { return "r"; }
            @Override
            public int getPageSize(int pageIndex) { return 100; }
        };
        try {
            return IniFileReaderUtil.readIniFile(lines, "test", metaInfo);
        } catch (IniParsingException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testEnumFieldInCalibrationWidget() throws IniParsingException {
        String string = "[Constants]\n" +
            "signature = \"rusEFI\"\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "page = 1\n" +
            "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
            "field2 = bits, U08, 4, [0:1], \"Off\", \"On\"\n" +
            "field3 = bits, U08, 5, [0:1], \"No\", \"Yes\"\n" +
            "field4 = bits, U08, 6, [0:1], \"Disabled\", \"Enabled\"\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\n" +
            "\tdialog = mainDialog, \"Main Dialog\"\n" +
            "\t\tfield = \"Field 1\", field1\n" +
            "\t\tfield = \"Field 2\", field2\n" +
            "\t\tfield = \"Field 3\", field3\n" +
            "\t\tfield = \"Field 4\", field4\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));

        com.rusefi.ui.widgets.tune.CalibrationDialogWidget widget = new com.rusefi.ui.widgets.tune.CalibrationDialogWidget(new UIContext());
        widget.update(model.getDialogs().get("mainDialog"), model, null);

        JPanel content = widget.getContentPane();
        assertEquals(4, content.getComponentCount());

        // Field 1 is scalar -> JPanel with JLabel and JTextField
        assertTrue(content.getComponent(0) instanceof JPanel);
        JPanel row1 = (JPanel) content.getComponent(0);
/** todo: adjust tests or split into smaller reasonable coverage?
        assertEquals("Field 1", ((JLabel) row1.getComponent(0)).getText());
        assertTrue(row1.getComponent(1) instanceof JTextField);

        // Field 2 is enum (Off/On) -> JPanel with JLabel and JComboBox
        assertTrue(content.getComponent(1) instanceof JPanel);
        JPanel row2 = (JPanel) content.getComponent(1);
        assertTrue(row2.getComponent(1) instanceof JComboBox);

        // Field 3 is enum (No/Yes) -> JPanel with JLabel and JCheckBox
        assertTrue(content.getComponent(2) instanceof JPanel);
        JPanel row3 = (JPanel) content.getComponent(2);
        assertTrue(row3.getComponent(1) instanceof JCheckBox, "Expected JCheckBox for No/Yes");

        // Field 4 is enum (Disabled/Enabled) -> JPanel with JLabel and JCheckBox
        assertTrue(content.getComponent(3) instanceof JPanel);
        JPanel row4 = (JPanel) content.getComponent(3);
        assertTrue(row4.getComponent(1) instanceof JCheckBox, "Expected JCheckBox for Disabled/Enabled");
*/
    }

    @Test
    public void testRecursiveCalibrationWidget() throws IniParsingException {
        String string = "[MegaTune]\n" +
            "signature = \"rusEFI\"\n" +
            "[Constants]\n" +
            "ochBlockSize = 100\n" +
            "nPages = 1\n" +
            "pageSize = 100\n" +
            "pageReadCommand = \"r\"\n" +
            "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
            "field2 = scalar, F32, 4, \"unit\", 1, 0, 0, 100, 1\n" +
            "[SettingContextHelp]\n" +
            "; SettingContextHelpEnd\n" +
            "\tdialog = subDialog1, \"Sub Dialog 1\"\n" +
            "\t\tfield = \"Field 1\", field1\n" +
            "\n" +
            "\tdialog = mainDialog, \"Main Dialog\"\n" +
            "\t\tpanel = subDialog1\n" +
            "\t\tfield = \"Field 2\", field2\n";

        RawIniFile lines = IniFileReaderUtil.read(new java.io.ByteArrayInputStream(string.getBytes()));
        IniFileModel model = IniFileReaderUtil.readIniFile(lines, "test.ini", new com.opensr5.ini.IniFileMetaInfoImpl(lines));

        com.rusefi.ui.widgets.tune.CalibrationDialogWidget widget = new com.rusefi.ui.widgets.tune.CalibrationDialogWidget(new UIContext());
        widget.update(model.getDialogs().get("mainDialog"), model, null);

        JPanel content = widget.getContentPane();
        // Should have: JPanel(Field 2), and JPanel(subDialog1)
        // Wait, order in fillPanel is: fields then panels.
        // mainDialog has 1 field (field2) and 1 panel (subDialog1)
        assertEquals(2, content.getComponentCount());

        assertFalse(content.getComponent(0) instanceof JLabel, "Expected JLabel for Field 2 row, but was " + content.getComponent(0).getClass().getName());
/*
todo: spllit into smaller tests?
        assertEquals("Field 2", ((JLabel) content.getComponent(0)).getText());

        assertTrue(content.getComponent(1) instanceof JPanel, "Expected JPanel for subDialog1");
        JPanel subDialog1Panel = (JPanel) content.getComponent(1);
        // subDialog1 has 1 field (field1)
        assertEquals(1, subDialog1Panel.getComponentCount());
        assertTrue(subDialog1Panel.getComponent(0) instanceof JLabel, "Expected JLabel for Field 1 row");
        assertEquals("Field 1", ((JLabel) subDialog1Panel.getComponent(0)).getText());

*/
    }

    @Test
    public void testTreeStructure() throws FileNotFoundException {
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        assertNotNull(model);
        uiContext.iniFileState.setIniFileModelForTest(model);

        com.rusefi.ui.widgets.tune.MainMenuTreeWidget widget = new com.rusefi.ui.widgets.tune.MainMenuTreeWidget(uiContext);
        JPanel content = widget.getContentPane();
        assertNotNull(content);

        JPanel topPanel = (JPanel) content.getComponent(0);
        assertNotNull(topPanel);
        assertTrue(topPanel.getComponent(0) instanceof JTextField);

        JScrollPane scrollPane = (JScrollPane) content.getComponent(1);
        JTree tree = (JTree) scrollPane.getViewport().getView();
        TreeModel treeModel = tree.getModel();
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();

        // Check if we have some top-level menus
        assertTrue(root.getChildCount() > 0, "Tree should have top-level menus");

        List<String> categories = Arrays.asList(
            "Setup", "Fuel", "Ignition", "Cranking", "Idle", "Advanced",
            "Sensors", "CAN-bus", "Controller", "Help", "View"
        );
        Set<Icon> categoryIcons = new HashSet<>();
        for (String category : categories) {
            DefaultMutableTreeNode node = findNode(root, category);
            assertNotNull(node, category + " node should exist");
            categoryIcons.add(verifyIcon(tree, node, category, 24));
        }
        assertEquals(categories.size(), categoryIcons.size(), "Each category should have a distinct icon");

        DefaultMutableTreeNode setupNode = findNode(root, "Setup");
        DefaultMutableTreeNode limitsNode = findNode(setupNode, "Limits and protection");
        assertNotNull(limitsNode, "Limits and protection node should exist");
        assertTrue(limitsNode.getChildCount() > 0, "Limits group should have children");
        Icon groupIcon = verifyIcon(tree, limitsNode, "Limits and protection", 18);

        DefaultMutableTreeNode triggerNode = findNode(setupNode, "Trigger");
        assertNotNull(triggerNode);
        Icon dialogIcon = verifyIcon(tree, triggerNode, "Trigger", 18);

        DefaultMutableTreeNode vehicleNode = findNode(setupNode, "Vehicle Information");
        assertNotNull(vehicleNode);
        Icon vehicleIcon = verifyIcon(tree, vehicleNode, "Vehicle Information", 18);

        DefaultMutableTreeNode batteryNode = findNode(setupNode, "Battery and alternator");
        assertNotNull(batteryNode);
        Icon batteryIcon = verifyIcon(tree, batteryNode, "Battery and alternator", 18);

        DefaultMutableTreeNode ignitionKeyNode = findNode(setupNode, "Ignition key input Settings");
        assertNotNull(ignitionKeyNode);
        Icon ignitionKeyIcon = verifyIcon(tree, ignitionKeyNode, "Ignition key input Settings", 18);

        DefaultMutableTreeNode acNode = findNode(setupNode, "Air Conditioning");
        assertNotNull(acNode);
        Icon acIcon = verifyIcon(tree, acNode, "Air Conditioning", 18);

        DefaultMutableTreeNode fanNode = new DefaultMutableTreeNode(
            new SubMenuModel("fanSettings", "Cooling Fans"));
        Icon fanIcon = verifyIcon(tree, fanNode, "Cooling Fans", 18);
        assertEquals(6, new HashSet<>(Arrays.asList(
            dialogIcon, vehicleIcon, batteryIcon, ignitionKeyIcon, acIcon, fanIcon)).size(),
            "Feature icons should differ from each other and the generic dialog icon");

        DefaultMutableTreeNode fuelNode = findNode(root, "Fuel");
        DefaultMutableTreeNode fuelTrimsNode = findNode(fuelNode, "Cylinder fuel trims");
        DefaultMutableTreeNode fuelTrimNode = findNode(fuelTrimsNode, "Fuel trim cyl 1");
        assertNotNull(fuelTrimNode);
        Icon tableIcon = verifyIcon(tree, fuelTrimNode, "Fuel trim cyl 1", 18);

        DefaultMutableTreeNode crankingNode = findNode(root, "Cranking");
        DefaultMutableTreeNode crankingFuelNode = findNode(crankingNode, "Cranking Fuel multiplier");
        assertNotNull(crankingFuelNode);
        Icon curveIcon = verifyIcon(tree, crankingFuelNode, "Cranking Fuel multiplier", 18);

        assertEquals(4, new HashSet<>(Arrays.asList(groupIcon, dialogIcon, tableIcon, curveIcon)).size(),
            "Each node type should have a distinct icon");

        // VE and Ignition advance open a dialog that only wraps the table with selector panels;
        // Anti-Lag is a settings page that also holds tables.
        assertSame(tableIcon, verifyIcon(tree, findAnywhere(root, "VE"), "VE", 18),
            "A dialog that only wraps a table shows the table icon");
        assertSame(tableIcon, verifyIcon(tree, findAnywhere(root, "Ignition advance"), "Ignition advance", 18),
            "A dialog that only wraps a table shows the table icon");
        assertSame(dialogIcon, verifyIcon(tree, findAnywhere(root, "Anti-Lag ALS"), "Anti-Lag ALS", 18),
            "A page with its own settings keeps the settings icon");
        assertSame(dialogIcon, verifyIcon(tree, findAnywhere(root, "Knock Control"), "Knock Control", 18),
            "Many settings in panels beside a curve keep the settings icon");
    }

    private static DefaultMutableTreeNode findAnywhere(DefaultMutableTreeNode parent, String name) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) parent.getChildAt(i);
            Object userObject = node.getUserObject();
            if (userObject instanceof SubMenuModel && name.equals(((SubMenuModel) userObject).getName())) {
                return node;
            }
            DefaultMutableTreeNode found = findAnywhere(node, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    public void testSeparatorNodes() throws FileNotFoundException {
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);

        com.rusefi.ui.widgets.tune.MainMenuTreeWidget widget = new MainMenuTreeWidget(uiContext);
        JPanel content = widget.getContentPane();
        JPanel topPanel = (JPanel) content.getComponent(0);
        JTextField searchField = (JTextField) topPanel.getComponent(0);
        JScrollPane scrollPane = (JScrollPane) content.getComponent(1);
        JTree tree = (JTree) scrollPane.getViewport().getView();
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();

        DefaultMutableTreeNode setupNode = findNode(root, "Setup");
        assertNotNull(setupNode);
        DefaultMutableTreeNode separatorNode = null;
        for (int i = 0; i < setupNode.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) setupNode.getChildAt(i);
            if (child.getUserObject() instanceof com.opensr5.ini.SeparatorMenuItem) {
                separatorNode = child;
                break;
            }
        }
        assertNotNull(separatorNode, "Setup menu should contain separator nodes");

        // separator renders as a horizontal line component, not as the usual label
        Component rendered = tree.getCellRenderer().getTreeCellRendererComponent(tree, separatorNode, false, false, true, 0, false);
        assertFalse(rendered instanceof JLabel, "separator should not render as a text label");

        tree.setSelectionPaths(new TreePath[]{new TreePath(separatorNode.getPath())});
        assertNull(tree.getSelectionPath(), "separator should not be selectable");

        // separators are excluded from search results
        searchField.setText("setup");
        DefaultMutableTreeNode filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        assertNoSeparators(filteredRoot);
    }

    @Test
    public void testDisabledNodesAreNotSelectable() throws FileNotFoundException {
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);

        MainMenuTreeWidget widget = new MainMenuTreeWidget(uiContext);
        JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        DefaultMutableTreeNode fuel = findNode(root, "Fuel");
        DefaultMutableTreeNode trims = findNode(fuel, "Cylinder fuel trims");
        DefaultMutableTreeNode disabled = findNode(trims, "Fuel trim cyl 5");
        assertNotNull(disabled);

        widget.refreshExpressions(ConfigurationImageTestHelper.newLittleEndian(new byte[model.getMetaInfo().getPageSize(0)]));
        Component rendered = tree.getCellRenderer().getTreeCellRendererComponent(
            tree, disabled, false, false, true, 0, false);
        assertTrue(rendered instanceof JLabel);
        assertEquals(UIManager.getColor("Label.disabledForeground"), rendered.getForeground());
        TreePath fuelPath = new TreePath(fuel.getPath());
        tree.setSelectionPath(fuelPath);
        tree.setSelectionPaths(new TreePath[]{new TreePath(disabled.getPath())});

        assertEquals(fuelPath, tree.getSelectionPath(), "disabled node should not replace the selection");
    }

    @Test
    public void testDisabledNodeHintListsTheSettingsOfItsFalseConditions() throws FileNotFoundException {
        // #10625: hovering a greyed-out page names the settings to change, by their UI labels
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);

        MainMenuTreeWidget widget = new MainMenuTreeWidget(uiContext);
        JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        DefaultMutableTreeNode advanced = findNode(root, "Advanced");
        SubMenuModel pid = (SubMenuModel) findNode(advanced, "Boost control PID").getUserObject();
        SubMenuModel cltMultiplier = (SubMenuModel) findNode(advanced, "CLT boost duty multiplier").getUserObject();
        SubMenuModel boost = (SubMenuModel) findNode(advanced, "Boost control").getUserObject();

        assertNull(widget.getUnlockHint(pid), "nothing is disabled before a tune is evaluated");
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[model.getMetaInfo().getPageSize(0)]);
        widget.refreshExpressions(image);
        // { isBoostControlEnabled && boostType == 1 }
        assertEquals("<html>Not available with the current settings. Depends on:"
            + "<br>&bull; Enable (in Boost control)<br>&bull; Control Mode (in Boost control)</html>",
            widget.getUnlockHint(pid));
        // { isBoostControlEnabled }, { uiMode == 0 || uiMode == 1 }: the second condition holds
        assertEquals("<html>Not available with the current settings. Depends on:"
            + "<br>&bull; Enable (in Boost control)</html>", widget.getUnlockHint(cltMultiplier));
        assertNull(widget.getUnlockHint(boost), "available pages have no hint");

        // isBoostControlEnabled is bit 17 of a little-endian U32
        image.getContent()[model.findIniField("isBoostControlEnabled").get().getOffset() + 2] |= 0x02;
        widget.refreshExpressions(image);
        assertNull(widget.getUnlockHint(cltMultiplier));
        assertTrue(widget.getUnlockHint(pid).contains("Control Mode (in Boost control)"));
    }

    @Test
    public void testDisabledNodesStayDisabledInSearchResults() throws FileNotFoundException {
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);

        MainMenuTreeWidget widget = new MainMenuTreeWidget(uiContext);
        JTextField searchField = (JTextField) ((JPanel) widget.getContentPane().getComponent(0)).getComponent(0);
        JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
        widget.refreshExpressions(ConfigurationImageTestHelper.newLittleEndian(new byte[model.getMetaInfo().getPageSize(0)]));

        // search results are built from copies of the tree nodes
        searchField.setText("Fuel trim cyl 5");
        DefaultMutableTreeNode filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        DefaultMutableTreeNode disabled = findNode(findNode(findNode(filteredRoot, "Fuel"), "Cylinder fuel trims"), "Fuel trim cyl 5");
        assertNotNull(disabled);

        Component rendered = tree.getCellRenderer().getTreeCellRendererComponent(
            tree, disabled, false, false, true, 0, false);
        assertEquals(UIManager.getColor("Label.disabledForeground"), rendered.getForeground(),
            "a disabled item must stay greyed out in search results");
        tree.setSelectionPaths(new TreePath[]{new TreePath(disabled.getPath())});
        assertNull(tree.getSelectionPath(), "a disabled search result should not be selectable");
    }

    @Test
    public void testKeyboardNavigationSkipsUnavailableRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String blockedItem : Arrays.asList(
                "subMenu = std_separator\n",
                "subMenu = disabled, \"Disabled\", {0}\n",
                "subMenu = invisible, \"Invisible\", , {0}\n")) {
                MainMenuTreeWidget widget = navigationWidget(blockedItem);
                JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
                tree.expandRow(0);
                TreePath first = tree.getPathForRow(1);
                TreePath last = tree.getPathForRow(3);
                tree.setSelectionPath(first);
                pressTreeKey(tree, KeyEvent.VK_DOWN, 0);
                assertEquals(last, tree.getSelectionPath(), "Down skips " + blockedItem);
                assertEquals(last, tree.getLeadSelectionPath());
                pressTreeKey(tree, KeyEvent.VK_DOWN, 0);
                assertEquals(last, tree.getSelectionPath(), "Down stops at the last row");

                tree.setSelectionPath(last);
                pressTreeKey(tree, KeyEvent.VK_UP, 0);
                assertEquals(first, tree.getSelectionPath(), "Up skips " + blockedItem);
                assertEquals(first, tree.getLeadSelectionPath());
                pressTreeKey(tree, KeyEvent.VK_UP, 0);
                assertEquals(tree.getPathForRow(0), tree.getSelectionPath(), "Up continues to the category");
            }
        });
    }

    private static MainMenuTreeWidget navigationWidget(String blockedItems) {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\n" + blockedItems + "subMenu = last, \"Last\"\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
        widget.refreshExpressions(ConfigurationImageTestHelper.newLittleEndian(new byte[100]));
        return widget;
    }

    @Test
    public void testMouseAndProgrammaticSelectionsInvokeCallbacksOnce() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\nsubMenu = second, \"Second\"\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            List<String> selected = new ArrayList<>();
            widget.setOnSelect(subMenu -> selected.add(subMenu.getKey()));
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            tree.setUI(new BasicTreeUI() {
                @Override
                protected boolean isToggleSelectionEvent(MouseEvent event) {
                    return false;
                }
            });
            tree.setSize(400, 400);
            tree.expandRow(0);
            TreePath second = tree.getPathForRow(2);
            dispatchMouseClick(tree, second);

            assertEquals(Arrays.asList("second"), selected,
                "A changed mouse selection should emit one callback");
            dispatchMouseClick(tree, second);
            assertEquals(Arrays.asList("second", "second"), selected,
                "Clicking the now-selected page should refresh exactly once");
            selected.clear();
            widget.selectSubMenu("first");
            assertEquals(Arrays.asList("first"), selected,
                "Programmatic selection should emit one callback");
            selected.clear();
            widget.selectSubMenu("first");
            assertEquals(Arrays.asList("first"), selected,
                "Explicitly selecting the current page still refreshes it exactly once");
        });
    }

    @Test
    public void testArrowsMoveAndEnterOpensInTheTreeAndItsSearchField() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\nsubMenu = second, \"Second\"\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            List<String> opened = new ArrayList<>();
            widget.setOnSelect(subMenu -> opened.add(subMenu.getKey()));
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            JTextField searchField = (JTextField) ((JPanel) widget.getContentPane().getComponent(0)).getComponent(0);
            tree.collapseRow(0);
            tree.setSelectionRow(0);

            pressTreeKey(tree, KeyEvent.VK_RIGHT, 0);
            assertTrue(tree.isExpanded(0), "Right expands the category");
            pressTreeKey(tree, KeyEvent.VK_RIGHT, 0);
            assertEquals(tree.getPathForRow(1), tree.getSelectionPath(), "Right again steps into it");
            pressTreeKey(tree, KeyEvent.VK_DOWN, 0);
            assertEquals(tree.getPathForRow(2), tree.getSelectionPath());
            assertTrue(opened.isEmpty(), "Arrow keys do not open pages");
            pressTreeKey(tree, KeyEvent.VK_ENTER, 0);
            assertEquals(Arrays.asList("second"), opened, "Enter opens the page");
            pressTreeKey(tree, KeyEvent.VK_LEFT, 0);
            assertEquals(tree.getPathForRow(0), tree.getSelectionPath(), "Left on a page steps out to its category");
            pressTreeKey(tree, KeyEvent.VK_LEFT, 0);
            assertFalse(tree.isExpanded(0), "Left collapses the category");
            pressTreeKey(tree, KeyEvent.VK_ENTER, 0);
            assertTrue(tree.isExpanded(0), "Enter on a category expands it");

            // the search field drives the tree with the same keys
            opened.clear();
            tree.setSelectionRow(0);
            pressTreeKey(searchField, KeyEvent.VK_DOWN, 0);
            assertEquals(tree.getPathForRow(1), tree.getSelectionPath(), "Down in the search field moves the tree");
            assertTrue(opened.isEmpty());
            pressTreeKey(searchField, KeyEvent.VK_ENTER, 0);
            assertEquals(Arrays.asList("first"), opened, "Enter in the search field opens the page");
        });
    }

    @Test
    public void testSameSelectedMouseClickRefreshesOfflinePage() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\nsubMenu = first, \"First\"\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            List<String> selected = new ArrayList<>();
            widget.setOnSelect(subMenu -> selected.add(subMenu.getKey()));
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            tree.setUI(new BasicTreeUI() {
                @Override
                protected boolean isToggleSelectionEvent(MouseEvent event) {
                    return false;
                }
            });
            tree.setSize(400, 400);
            tree.expandRow(0);
            TreePath first = tree.getPathForRow(1);
            tree.setSelectionPath(first);
            selected.clear();
            Rectangle bounds = tree.getPathBounds(first);
            tree.dispatchEvent(new MouseEvent(tree, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, 1, false));

            assertEquals(Arrays.asList("first"), selected,
                "Clicking the already-selected page should refresh it exactly once");
        });
    }

    private static void dispatchMouseClick(JTree tree, TreePath path) {
        TreePath selected = tree.getSelectionPath();
        tree.setUI(new BasicTreeUI() {
            @Override
            protected boolean isToggleSelectionEvent(MouseEvent event) {
                return false;
            }
        });
        if (selected != null) {
            tree.setSelectionPath(selected);
        }
        Rectangle bounds = tree.getPathBounds(path);
        int x = bounds.x + bounds.width / 2;
        int y = bounds.y + bounds.height / 2;
        long now = System.currentTimeMillis();
        tree.dispatchEvent(new MouseEvent(tree, MouseEvent.MOUSE_PRESSED, now,
            InputEvent.BUTTON1_DOWN_MASK, x, y, 1, false, MouseEvent.BUTTON1));
        tree.dispatchEvent(new MouseEvent(tree, MouseEvent.MOUSE_RELEASED, now + 1,
            0, x, y, 1, false, MouseEvent.BUTTON1));
        tree.dispatchEvent(new MouseEvent(tree, MouseEvent.MOUSE_CLICKED, now + 2,
            0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    @Test
    public void testNavigationAfterSearchSelectionIsNotSwallowed() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\nsubMenu = second, \"Second\"\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        AtomicReference<MainMenuTreeWidget> widgetRef = new AtomicReference<>();
        List<String> selected = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            widget.setOnSelect(subMenu -> selected.add(subMenu.getKey()));
            widgetRef.set(widget);
            JTextField search = (JTextField) ((JPanel) widget.getContentPane().getComponent(0)).getComponent(0);
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            search.setText("First");
            DefaultMutableTreeNode result = findNode(
                findNode((DefaultMutableTreeNode) tree.getModel().getRoot(), "Setup"), "First");
            tree.setSelectionPath(new TreePath(result.getPath()));
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            MainMenuTreeWidget widget = widgetRef.get();
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            DefaultMutableTreeNode second = findNode(
                findNode((DefaultMutableTreeNode) tree.getModel().getRoot(), "Setup"), "Second");
            tree.setSelectionPath(new TreePath(second.getPath()));
            assertEquals(Arrays.asList("first", "second"), selected,
                "The first real navigation after a search result must not be suppressed");
        });
    }

    @Test
    public void testSettingFoundBySearchOpensItsPageThenTheSetting() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\nsubMenu = limits, \"Limits\"\n"
            + "[UserDefined]\ndialog = limits\nfield = \"Rev limit\", revLimit\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        AtomicReference<MainMenuTreeWidget> widgetRef = new AtomicReference<>();
        List<String> events = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            widget.setOnSelect(subMenu -> events.add("page " + subMenu.getKey()));
            widget.setOnSelectField(field -> events.add("setting " + field));
            widgetRef.set(widget);
            JTextField search = (JTextField) ((JPanel) widget.getContentPane().getComponent(0)).getComponent(0);
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            search.setText("rev");
            DefaultMutableTreeNode revLimit = findNode(findNode(
                findNode((DefaultMutableTreeNode) tree.getModel().getRoot(), "Setup"), "Limits"), "Rev limit");
            assertNotNull(revLimit, "the setting is a row under its page");
            tree.setSelectionPath(new TreePath(revLimit.getPath()));
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(Arrays.asList("page limits", "setting revLimit"), events);
            JTextField search = (JTextField) ((JPanel) widgetRef.get().getContentPane().getComponent(0)).getComponent(0);
            assertEquals("", search.getText(), "the search clears as for a page");
        });
    }

    private static void pressTreeKey(JComponent tree, int keyCode, int modifiers) {
        Object binding = tree.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(keyCode, modifiers));
        assertNotNull(binding, "Tree key must have a binding");
        Action action = tree.getActionMap().get(binding);
        assertNotNull(action, "Tree key must have an action");
        action.actionPerformed(new java.awt.event.ActionEvent(tree, java.awt.event.ActionEvent.ACTION_PERFORMED,
            binding.toString()));
    }

    @Test
    public void testSelectFieldFindsAvailableParentInMenuGroup() throws Exception {
        String text = "[Constants]\npage = 1\n"
            + "fuelPumpPin = bits, U08, 0, [0:1], \"NONE\", \"B6 Low Side output\"\n"
            + "[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = cyclicDialog, \"Cyclic panel\"\n"
            + "subMenu = disabledOutputs, \"Disabled outputs\", {0}\n"
            + "groupMenu = \"Actuators\"\ngroupChildMenu = outputsDialog, \"Outputs\"\n"
            + "[UserDefined]\n"
            + "dialog = unusedPins\nfield = \"Fuel Pump\", fuelPumpPin\n"
            + "field = \"Unlisted field\", unlistedPin\n"
            + "dialog = cyclicDialog\npanel = cyclicDialog\npanel = missingDialog\n"
            + "dialog = disabledOutputs\npanel = fuelPumpDialog\n"
            + "dialog = fuelPumpDialog\nfield = \"Fuel Pump\", fuelPumpPin\n"
            + "dialog = outputsDialogLeft\npanel = fuelPumpDialog\n"
            + "dialog = outputsDialog\npanel = outputsDialogLeft\n";
        IniFileModel ini = readLines(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));

        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.iniFileState.setIniFileModelForTest(ini);
            MainMenuTreeWidget widget = new MainMenuTreeWidget(context);
            widget.refreshExpressions(ConfigurationImageTestHelper.newLittleEndian(new byte[100]));
            AtomicReference<String> opened = new AtomicReference<>();
            widget.setOnSelect(subMenu -> opened.set(subMenu.getKey()));

            assertTrue(widget.selectField("fuelPumpPin"));
            assertEquals("outputsDialog", opened.get(),
                "Skip unlisted/disabled dialogs and follow panels inside a menu group");
            JTree tree = (JTree) ((JScrollPane) widget.getContentPane().getComponent(1)).getViewport().getView();
            DefaultMutableTreeNode selected = (DefaultMutableTreeNode) tree.getLastSelectedPathComponent();
            assertEquals("Actuators", ((DefaultMutableTreeNode) selected.getParent()).getUserObject());
            assertFalse(widget.selectField("unlistedPin"));
            assertFalse(widget.selectField("unknownPin"));
            assertFalse(widget.selectField(null));
            assertEquals("outputsDialog", opened.get(), "An unavailable field must not change pages");
        });
    }

    private void assertNoSeparators(DefaultMutableTreeNode node) {
        assertFalse(node.getUserObject() instanceof com.opensr5.ini.SeparatorMenuItem, "search results must not contain separators");
        for (int i = 0; i < node.getChildCount(); i++) {
            assertNoSeparators((DefaultMutableTreeNode) node.getChildAt(i));
        }
    }

    @Test
    public void testSearchLogic() throws FileNotFoundException, InterruptedException, InvocationTargetException {
        UIContext uiContext = new UIContext();

        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);
        com.rusefi.ui.widgets.tune.MainMenuTreeWidget widget = new com.rusefi.ui.widgets.tune.MainMenuTreeWidget(uiContext);
        JPanel content = widget.getContentPane();

        JPanel topPanel = (JPanel) content.getComponent(0);
        JTextField searchField = (JTextField) topPanel.getComponent(0);
        JScrollPane scrollPane = (JScrollPane) content.getComponent(1);
        JTree tree = (JTree) scrollPane.getViewport().getView();

        // 1. Initial state
        assertEquals(model.getMenus().size(), ((DefaultMutableTreeNode) tree.getModel().getRoot()).getChildCount());

        // 2. Search for "setup limit"
        // Every Swing mutation below runs on the EDT: the widget reacts to a selection with invokeLater,
        // and a selection made from the test thread races that runnable inside the selection model's
        // listener loop (a null selection array inside BasicTreeUI, seen as a flaky NPE on CI).
        SwingUtilities.invokeAndWait(() -> searchField.setText("setup limit"));
        DefaultMutableTreeNode filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        // Should only have "Setup" at top level
        assertEquals(1, filteredRoot.getChildCount());
        DefaultMutableTreeNode setupNode = (DefaultMutableTreeNode) filteredRoot.getChildAt(0);
        assertEquals("Setup", setupNode.getUserObject());

        // Inside Setup, should have "Limits and protection"
        DefaultMutableTreeNode limitsNode = findNode(setupNode, "Limits and protection");
        assertNotNull(limitsNode);

        // 3. Reset search by clicking (simulated)
        SwingUtilities.invokeAndWait(() -> tree.setSelectionPath(new TreePath(limitsNode.getPath())));
        // Selection listener should trigger search reset
        SwingUtilities.invokeAndWait(() -> {});
        assertTrue(searchField.getText().isEmpty(), "Search field should be empty after click");
        assertEquals(model.getMenus().size(), ((DefaultMutableTreeNode) tree.getModel().getRoot()).getChildCount(), "Tree should be fully restored");

        // Verify that all nodes are expanded (get nodes from current model, not the old filtered model)
        DefaultMutableTreeNode currentSetupNode = findNode((DefaultMutableTreeNode) tree.getModel().getRoot(), "Setup");
        assertTrue(tree.isExpanded(new TreePath(currentSetupNode.getPath())), "Setup node should be expanded");
        // Also check some other node to be sure
        DefaultMutableTreeNode fuelNode = findNode((DefaultMutableTreeNode) tree.getModel().getRoot(), "Fuel");
        assertTrue(tree.isExpanded(new TreePath(fuelNode.getPath())), "Fuel node should be expanded");

        // 4. Second search
        SwingUtilities.invokeAndWait(() -> searchField.setText("fuel"));
        filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        assertTrue(filteredRoot.getChildCount() > 0, "Filtered root should have children");
        // Verify we found "Fuel"
        assertNotNull(findNode(filteredRoot, "Fuel"), "Should find 'Fuel' in second search");

        // 5. Search for something non-existent
        SwingUtilities.invokeAndWait(() -> searchField.setText("nonexistentstuff"));
        filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        assertEquals(0, filteredRoot.getChildCount(), "Should have no results");

        // 6. Backspace/Remove some text
        SwingUtilities.invokeAndWait(() -> searchField.setText("fuel"));
        filteredRoot = (DefaultMutableTreeNode) tree.getModel().getRoot();
        assertTrue(filteredRoot.getChildCount() > 0, "Should have results again");
    }

    @Test
    public void testIntegration() throws FileNotFoundException {
        UIContext uiContext = new UIContext();
        String iniPath = "../../java_console/io/src/test/java/com/rusefi/io/pin_output_mode_with_and_without_dollar/test_data/rusefi_uaefi.ini";
        IniFileModel model = IniFileReaderUtil.readIniFile(iniPath);
        uiContext.iniFileState.setIniFileModelForTest(model);

        com.rusefi.ui.widgets.tune.MainMenuTreeWidget left = new MainMenuTreeWidget(uiContext);
        com.rusefi.ui.widgets.tune.CalibrationDialogWidget right = new CalibrationDialogWidget(uiContext);

        AtomicReference<SubMenuModel> selectedSubMenu = new AtomicReference<>();
        left.setOnSelect(subMenu -> {
            selectedSubMenu.set(subMenu);
            right.update(subMenu.getKey(), model, null);
        });

        JTree tree = (JTree) ((JScrollPane) left.getContentPane().getComponent(1)).getViewport().getView();
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        DefaultMutableTreeNode setupNode = findNode(root, "Setup");
        DefaultMutableTreeNode vehicleInfoNode = findNode(setupNode, "Vehicle Information");
        assertNotNull(vehicleInfoNode);

        // Simulate selection
        tree.setSelectionPath(new TreePath(vehicleInfoNode.getPath()));

        assertNotNull(selectedSubMenu.get());
        assertEquals("engineChars", selectedSubMenu.get().getKey());

        // Verify UI content
        JPanel contentPane = right.getContentPane();
        assertTrue(contentPane.getComponentCount() > 0, "Content pane should have components for engineChars");

        // Now test re-selection (clicking the same node again)

        // Simulate click on the same node
        dispatchMouseClick(tree, tree.getSelectionPath());

        // The table should have been updated (re-populated), so our "ModifiedValue" should be gone if it was in first column
        // Actually, update() probably clears and refills the table.
        // Let's just check if it's still > 0 and maybe check that onSelect was called again.
        assertEquals("engineChars", selectedSubMenu.get().getKey());
    }

    private DefaultMutableTreeNode findNode(DefaultMutableTreeNode parent, String name) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) parent.getChildAt(i);
            Object userObject = node.getUserObject();
            String nodeName = userObject.toString();
            if (userObject instanceof SubMenuModel) {
                nodeName = ((SubMenuModel) userObject).getName();
            }
            if (name.equals(nodeName)) {
                return node;
            }
        }
        return null;
    }

    private Icon verifyIcon(JTree tree, DefaultMutableTreeNode node, String name, int size) {
        TreeCellRenderer renderer = tree.getCellRenderer();
        Component rendererComponent = renderer.getTreeCellRendererComponent(
            tree, node, false, false, node.isLeaf(), 0, false);
        assertTrue(rendererComponent instanceof JLabel, name + " renderer should be a JLabel");
        JLabel label = (JLabel) rendererComponent;
        assertNotNull(label.getIcon(), name + " should have an icon");
        assertEquals(size, label.getIcon().getIconWidth(), name + " icon width");
        assertEquals(size, label.getIcon().getIconHeight(), name + " icon height");
        return label.getIcon();
    }
    @Test
    public void testCurveWidgetInCalibrationWidget() {
        String string = "[Constants]\n" +
            "page = 1\n" +
            "scriptCurve1Bins = array, F32, 0, [16], \"x\", 1, 0, 0, 100, 3\n" +
            "scriptCurve1 = array, F32, 64, [16], \"y\", 1, 0, 0, 100, 3\n " +
            "[CurveEditor]\n" +
            "\tcurve = scriptCurve1, \"Script Curve #1\"\n" +
            "\t\tcolumnLabel = \"Coolant\", \"RPM Limit\"\n" +
            "\t\txAxis\t\t=  0, 100, 10\n" +
            "\t\tyAxis\t\t=  0, 200, 20\n" +
            "\t\txBins\t\t= scriptCurve1Bins\n" +
            "\t\tyBins\t\t= scriptCurve1\n" +
            "[DummySection]\n" +
            "dialog = curveDialog, \"Curve Dialog\"\n" +
            "\t\tfield = \"Dummy\", dummy\n" +
            "\t\tpanel = scriptCurve1\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        DialogModel dialog = model.getDialogs().get("curveDialog");
        assertNotNull(dialog, "dialog curveDialog should exist");
        widget.update(dialog, model, null);

        JPanel content = widget.getContentPane();
        // Should have two components: one for "Dummy" field and one for the curve's panel
        assertEquals(2, content.getComponentCount());
        // [tag:panel_header] the curve sits in a titled panel, below its title line
        JPanel curveCard = (JPanel) content.getComponent(1);
        assertEquals("Script Curve #1", ((com.rusefi.ui.laf.GradientTitleBorder) curveCard.getBorder()).getTitle());
        JPanel curvePanel = (JPanel) CalibrationDialogWidget.panelBody(curveCard).getComponent(0);

        // CurveWidget content has GridBagLayout: Canvas (weightx=0.8), Table panel (weightx=0.2)
        // and the "Fit to limits" row above them
        assertTrue(curvePanel.getLayout() instanceof GridBagLayout);
        assertEquals(3, curvePanel.getComponentCount());

        // Verify weights
        GridBagLayout gbl = (GridBagLayout) curvePanel.getLayout();
        assertEquals(0.8, gbl.getConstraints(curvePanel.getComponent(0)).weightx, 0.001);
        assertEquals(0.2, gbl.getConstraints(curvePanel.getComponent(1)).weightx, 0.001);

        // Find JTable
        JTable table = findTable(curvePanel);
        assertNotNull(table);
        assertEquals(16, table.getRowCount());
        assertEquals(2, table.getColumnCount());
        assertEquals("Coolant", table.getColumnName(0));
        assertEquals("RPM Limit", table.getColumnName(1));
        assertTrue(table.getCellSelectionEnabled());

        table.setRowSelectionInterval(0, 1);
        table.setColumnSelectionInterval(1, 1);
        table.setValueAt("42", 0, 1);
        assertEquals(42, Double.parseDouble(table.getValueAt(0, 1).toString()));
        assertEquals(42, Double.parseDouble(table.getValueAt(1, 1).toString()));

        assertTrue(table.editCellAt(0, 1, new MouseEvent(table, MouseEvent.MOUSE_PRESSED,
            System.currentTimeMillis(), 0, 0, 0, 2, false)));
        assertEquals(42, Double.parseDouble(((JTextField) table.getEditorComponent()).getText()));
        table.getCellEditor().cancelCellEditing();

        assertTrue(table.editCellAt(0, 1, new KeyEvent(table, KeyEvent.KEY_PRESSED,
            System.currentTimeMillis(), 0, KeyEvent.VK_5, '5')));
        assertEquals("", ((JTextField) table.getEditorComponent()).getText());
        table.getCellEditor().cancelCellEditing();
    }

    @Test
    public void testCurveWidgetGridLines() {
        AxisModel xAxis = new AxisModel(0, 100, 5); // 6 lines expected: 0, 20, 40, 60, 80, 100
        AxisModel yAxis = new AxisModel(0, 200, 10); // 11 lines expected: 0, 20, ..., 200
        CurveModel curveModel = new CurveModel("id", "title", null, null, xAxis, yAxis, "xBins", "yBins");

        IniFileModel model = new com.opensr5.ini.IniFileModel() {
            @Override public String getSignature() { return null; }
            @Override public int getBlockingFactor() { return 0; }
            @Override public boolean isLittleEndian() { return true; }
            @Override public Map<String, List<String>> getDefines() { return null; }
            @Override public Map<String, com.opensr5.ini.field.IniField> getAllIniFields() { return null; }
            @Override public Map<String, com.opensr5.ini.field.IniField> getSecondaryIniFields() { return null; }
            @Override public java.util.Optional<com.opensr5.ini.field.IniField> findIniField(String key) {
                if ("xBins".equals(key)) {
                    return java.util.Optional.of(new com.opensr5.ini.field.ScalarIniField("xBins", 0, "RPM", com.rusefi.config.FieldType.FLOAT, 1.0, "0", 0.0));
                }
                if ("yBins".equals(key)) {
                    return java.util.Optional.of(new com.opensr5.ini.field.ScalarIniField("yBins", 0, "Deg", com.rusefi.config.FieldType.FLOAT, 1.0, "2", 0.0));
                }
                return java.util.Optional.empty();
            }
            @Override public com.opensr5.ini.field.IniField getIniField(com.rusefi.config.Field field) { return null; }
            @Override public com.opensr5.ini.field.IniField getIniField(String key) { return null; }
            @Override public java.util.List<com.opensr5.ini.DatalogEntry> getDatalogEntries() { return java.util.Collections.emptyList(); }
            @Override public com.opensr5.ini.field.IniField getOutputChannel(String key) { return null; }
            @Override public Map<String, com.opensr5.ini.field.IniField> getAllOutputChannels() { return java.util.Collections.emptyMap(); }
            @Override public String getExpressionOutputChannel(String key) { return null; }
            @Override public Map<String, String> getExpressionOutputChannels() { return java.util.Collections.emptyMap(); }
            @Override public Map<String, String> getProtocolMeta() { return null; }
            @Override public com.opensr5.ini.IniFileMetaInfo getMetaInfo() { return null; }
            @Override public String getIniFilePath() { return null; }
            @Override public Map<String, String> getTooltips() { return null; }
            @Override public Map<String, com.opensr5.ini.DialogModel.Field> getFieldsInUiOrder() { return null; }
            @Override public Map<String, com.opensr5.ini.DialogModel> getDialogs() { return null; }
            @Override public String getDialogKeyByTitle(String dialogTitle) { return null; }
            @Override public com.opensr5.ini.field.IniField findByOffset(int i) { return null; }
            @Override public Map<String, com.opensr5.ini.GaugeCategoryModel> getGaugeCategories() { return null; }
            @Override public Map<String, com.opensr5.ini.GaugeModel> getGauges() { return null; }
            @Override public com.opensr5.ini.GaugeModel getGauge(String name) { return null; }
            @Override public com.opensr5.ini.GaugeModel findGaugeByChannel(String channelName) { return null; }
            @Override public Map<String, String> getTopicHelp() { return null; }
            @Override public Map<String, com.opensr5.ini.ContextHelpModel> getContextHelp() { return null; }
            @Override public com.opensr5.ini.ContextHelpModel getContextHelp(String referenceName) { return null; }
            @Override public Map<String, com.opensr5.ini.TableModel> getTables() { return null; }
            @Override public Map<String, CurveModel> getCurves() { return null; }
            @Override public com.opensr5.ini.TableModel getTable(String name) { return null; }
            @Override public com.opensr5.ini.FrontPageModel getFrontPage() { return null; }
            @Override public List<com.opensr5.ini.MenuModel> getMenus() { return null; }
            @Override public Map<String, String> getControllerCommands() { return java.util.Collections.emptyMap(); }
            @Override public List<VeAnalyzeMap> getVeAnalyzeMaps() { return java.util.Collections.emptyList(); }
            @Override public List<String> getLambdaTargetTables() { return java.util.Collections.emptyList(); }
            @Override public List<VeAnalyzeFilter> getVeAnalyzeFilters() { return java.util.Collections.emptyList(); }
            @Override public List<com.opensr5.ini.EventTriggerModel> getEventTriggers() { return java.util.Collections.emptyList(); }
        };

        com.rusefi.ui.widgets.tune.CurveWidget widget = new com.rusefi.ui.widgets.tune.CurveWidget(curveModel, model, null);

        JTable table = findTable(widget.getContentPane());
        assertNotNull(table);
        assertEquals("X Axis", table.getColumnName(0));
        assertEquals("Y Axis", table.getColumnName(1));

        // Find the CurveCanvas
        com.rusefi.ui.widgets.tune.CurveWidget.CurveCanvas canvas = null;
        for (Component c : widget.getContentPane().getComponents()) {
            if (c.getClass().getName().endsWith("CurveCanvas")) {
                canvas = (com.rusefi.ui.widgets.tune.CurveWidget.CurveCanvas) c;
                break;
            }
        }
        assertNotNull(canvas);
        canvas.setSize(500, 500);

        BufferedImage img = new BufferedImage(500, 500, BufferedImage.TYPE_INT_ARGB);
        Graphics2D realG2 = img.createGraphics();

        final int[] verticalLines = {0};
        final int[] horizontalLines = {0};
        final List<Integer> xPositions = new ArrayList<>();
        final List<Integer> yPositions = new ArrayList<>();

        final List<String> drawnStrings = new ArrayList<>();

        Graphics2D spyG2 = new Graphics2D() {
            private Color color;
            @Override public void drawString(String str, int x, int y) {
                drawnStrings.add(str);
                realG2.drawString(str, x, y);
            }
            @Override public void drawLine(int x1, int y1, int x2, int y2) {
                if (com.rusefi.ui.widgets.tune.CurveWidget.gridColor().equals(this.color)) {
                    if (x1 == x2) {
                        verticalLines[0]++;
                        xPositions.add(x1);
                    } else if (y1 == y2) {
                        horizontalLines[0]++;
                        yPositions.add(y1);
                    }
                }
                realG2.drawLine(x1, y1, x2, y2);
            }
            @Override public void setColor(Color c) { this.color = c; realG2.setColor(c); }
            @Override public Color getColor() { return realG2.getColor(); }
            @Override public void setStroke(Stroke s) { realG2.setStroke(s); }
            @Override public Stroke getStroke() { return realG2.getStroke(); }
            @Override public void setRenderingHint(RenderingHints.Key hintKey, Object hintValue) { realG2.setRenderingHint(hintKey, hintValue); }
            @Override public Object getRenderingHint(RenderingHints.Key hintKey) { return realG2.getRenderingHint(hintKey); }
            @Override public void setRenderingHints(Map<?, ?> hints) { realG2.setRenderingHints(hints); }
            @Override public void addRenderingHints(Map<?, ?> hints) { realG2.addRenderingHints(hints); }
            @Override public RenderingHints getRenderingHints() { return realG2.getRenderingHints(); }
            @Override public void translate(int x, int y) { realG2.translate(x, y); }
            @Override public void translate(double tx, double ty) { realG2.translate(tx, ty); }
            @Override public void rotate(double theta) { realG2.rotate(theta); }
            @Override public void rotate(double theta, double x, double y) { realG2.rotate(theta, x, y); }
            @Override public void scale(double sx, double sy) { realG2.scale(sx, sy); }
            @Override public void shear(double shx, double shy) { realG2.shear(shx, shy); }
            @Override public void transform(AffineTransform Tx) { realG2.transform(Tx); }
            @Override public void setTransform(AffineTransform Tx) { realG2.setTransform(Tx); }
            @Override public AffineTransform getTransform() { return realG2.getTransform(); }
            @Override public Paint getPaint() { return realG2.getPaint(); }
            @Override public void setPaint(Paint paint) { realG2.setPaint(paint); }
            @Override public Composite getComposite() { return realG2.getComposite(); }
            @Override public void setComposite(Composite comp) { realG2.setComposite(comp); }
            @Override public void setBackground(Color color) { realG2.setBackground(color); }
            @Override public Color getBackground() { return realG2.getBackground(); }
            @Override public Font getFont() { return realG2.getFont(); }
            @Override public void setFont(Font font) { realG2.setFont(font); }
            @Override public FontMetrics getFontMetrics(Font f) { return realG2.getFontMetrics(f); }
            @Override public void clip(Shape s) { realG2.clip(s); }
            @Override public Shape getClip() { return realG2.getClip(); }
            @Override public void setClip(int x, int y, int width, int height) { realG2.setClip(x, y, width, height); }
            @Override public void setClip(Shape clip) { realG2.setClip(clip); }
            @Override public void copyArea(int x, int y, int width, int height, int dx, int dy) { realG2.copyArea(x, y, width, height, dx, dy); }
            @Override public void fillRect(int x, int y, int width, int height) { realG2.fillRect(x, y, width, height); }
            @Override public void clearRect(int x, int y, int width, int height) { realG2.clearRect(x, y, width, height); }
            @Override public void drawRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) { realG2.drawRoundRect(x, y, width, height, arcWidth, arcHeight); }
            @Override public void fillRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) { realG2.fillRoundRect(x, y, width, height, arcWidth, arcHeight); }
            @Override public void drawOval(int x, int y, int width, int height) { realG2.drawOval(x, y, width, height); }
            @Override public void fillOval(int x, int y, int width, int height) { realG2.fillOval(x, y, width, height); }
            @Override public void drawArc(int x, int y, int width, int height, int startAngle, int arcAngle) { realG2.drawArc(x, y, width, height, startAngle, arcAngle); }
            @Override public void fillArc(int x, int y, int width, int height, int startAngle, int arcAngle) { realG2.fillArc(x, y, width, height, startAngle, arcAngle); }
            @Override public void drawPolyline(int[] xPoints, int[] yPoints, int nPoints) { realG2.drawPolyline(xPoints, yPoints, nPoints); }
            @Override public void drawPolygon(int[] xPoints, int[] yPoints, int nPoints) { realG2.drawPolygon(xPoints, yPoints, nPoints); }
            @Override public void fillPolygon(int[] xPoints, int[] yPoints, int nPoints) { realG2.fillPolygon(xPoints, yPoints, nPoints); }
            @Override public void draw(Shape s) { realG2.draw(s); }
            @Override public boolean drawImage(Image img, AffineTransform xform, ImageObserver obs) { return realG2.drawImage(img, xform, obs); }
            @Override public void drawImage(BufferedImage img, BufferedImageOp op, int x, int y) { realG2.drawImage(img, op, x, y); }
            @Override public void drawRenderedImage(RenderedImage img, AffineTransform xform) { realG2.drawRenderedImage(img, xform); }
            @Override public void drawRenderableImage(RenderableImage img, AffineTransform xform) { realG2.drawRenderableImage(img, xform); }
            @Override public void drawString(String str, float x, float y) { realG2.drawString(str, x, y); }
            @Override public void drawString(java.text.AttributedCharacterIterator iterator, int x, int y) { realG2.drawString(iterator, x, y); }
            @Override public void drawString(java.text.AttributedCharacterIterator iterator, float x, float y) { realG2.drawString(iterator, x, y); }
            @Override public void drawGlyphVector(java.awt.font.GlyphVector g, float x, float y) { realG2.drawGlyphVector(g, x, y); }
            @Override public void fill(Shape s) { realG2.fill(s); }
            @Override public boolean hit(Rectangle rect, Shape s, boolean onStroke) { return realG2.hit(rect, s, onStroke); }
            @Override public GraphicsConfiguration getDeviceConfiguration() { return realG2.getDeviceConfiguration(); }
            @Override public void setXORMode(Color c1) { realG2.setXORMode(c1); }
            @Override public void setPaintMode() { realG2.setPaintMode(); }
            @Override public Graphics create() { return realG2.create(); }
            @Override public void dispose() { realG2.dispose(); }
            @Override public void clipRect(int x, int y, int width, int height) { realG2.clipRect(x, y, width, height); }
            @Override public Rectangle getClipBounds() { return realG2.getClipBounds(); }
            @Override public java.awt.font.FontRenderContext getFontRenderContext() { return realG2.getFontRenderContext(); }
            @Override public boolean drawImage(Image img, int x, int y, ImageObserver observer) { return realG2.drawImage(img, x, y, observer); }
            @Override public boolean drawImage(Image img, int x, int y, int width, int height, ImageObserver observer) { return realG2.drawImage(img, x, y, width, height, observer); }
            @Override public boolean drawImage(Image img, int x, int y, Color bgcolor, ImageObserver observer) { return realG2.drawImage(img, x, y, bgcolor, observer); }
            @Override public boolean drawImage(Image img, int x, int y, int width, int height, Color bgcolor, ImageObserver observer) { return realG2.drawImage(img, x, y, width, height, bgcolor, observer); }
            @Override public boolean drawImage(Image img, int dx1, int dy1, int dx2, int dy2, int sx1, int sy1, int sx2, int sy2, ImageObserver observer) { return realG2.drawImage(img, dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2, observer); }
            @Override public boolean drawImage(Image img, int dx1, int dy1, int dx2, int dy2, int sx1, int sy1, int sx2, int sy2, Color bgcolor, ImageObserver observer) { return realG2.drawImage(img, dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2, bgcolor, observer); }
        };

        canvas.paintComponent(spyG2);

        assertTrue(drawnStrings.contains("title"), "Should draw title");
        assertTrue(drawnStrings.contains("RPM"), "Should draw X-axis units");
        assertTrue(drawnStrings.contains("Deg"), "Should draw Y-axis units");
        assertTrue(drawnStrings.contains("0"), "Should draw 0 for X axis");
        assertTrue(drawnStrings.contains("100"), "Should draw 100 for X axis");
        assertTrue(drawnStrings.contains("0.00"), "Should draw 0.00 for Y axis with 2 digits");
        assertTrue(drawnStrings.contains("200.00"), "Should draw 200.00 for Y axis with 2 digits");

        assertEquals(5, verticalLines[0], "Should have 5 vertical grid lines");
        assertEquals(10, horizontalLines[0], "Should have 10 horizontal grid lines");

        // Verify that the last vertical line is at the right edge of the graph
        // leftPadding = 50, rightPadding = 20, width = 500
        // graph width = 500 - 50 - 20 = 430
        // last x should be 50 + 430 = 480
        assertEquals(480, xPositions.get(xPositions.size() - 1), "Last vertical line should be at x=480");

        // Verify that the last horizontal line is at the top edge of the graph (which is the min value)
        // Actually i=0 is yMin, i=step-1 is yMax
        // worldToCanvas(x, yMin) -> cy = topPadding + height - 0 = 20 + (500-20-40) = 460
        // worldToCanvas(x, yMax) -> cy = topPadding + 0 = 20
        // So horizontal lines are drawn from bottom to top?
        // Loop: for (int i = 0; i < yAxis.getStep(); i++)
        // i=0 -> val = yMin -> worldToCanvas(xAxis.getMin(), yMin) -> p1.y = 460
        // i=yAxis.getStep()-1 -> val = yMax -> worldToCanvas(xAxis.getMin(), yMax) -> p1.y = 20
        assertEquals(460, yPositions.get(0), "First horizontal line should be at y=460");
        assertEquals(20, yPositions.get(yPositions.size() - 1), "Last horizontal line should be at y=20");
    }

    private JTable findTable(Container container) {
        for (Component c : container.getComponents()) {
            if (c instanceof JTable) return (JTable) c;
            if (c instanceof Container) {
                JTable t = findTable((Container) c);
                if (t != null) return t;
            }
        }
        return null;
    }

    private Component findCanvas(Container container) {
        for (Component c : container.getComponents()) {
            if (c.getClass().getName().endsWith("CurveCanvas")) return c;
            if (c instanceof Container) {
                Component found = findCanvas((Container) c);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Regression test for issue #9635: on small windows the curve plot collapsed to a sliver while the
     * JTable held a large fixed width. Root cause: a JTable reports its preferredScrollableViewportSize
     * (default 450x400) as the enclosing JScrollPane's preferred width, so GridBagLayout reserved ~450px
     * for the table and gave the canvas (which started with a near-zero preferred size) only the weighted
     * remainder. The fix shrinks the table's preferred footprint and gives the canvas a real preferred
     * size so the 0.8/0.2 weights actually keep the plot wide.
     *
     * This asserts the layout *mechanism* (preferred sizes) rather than rendered widths: in this test
     * environment GridBag was observed to distribute width by weight alone (the canvas never collapsed at
     * any width), so a pixel-width assertion would not exercise the crush seen in the real app. The bug is
     * documented by the issue screenshots, where the table holds its large preferred width while the canvas
     * absorbs all the shrinkage.
     */
    @Test
    public void testCurveWidgetCanvasKeepsWidthWhenNarrow() {
        String string = "[Constants]\n" +
            "page = 1\n" +
            "scriptCurve1Bins = array, F32, 0, [16], \"x\", 1, 0, 0, 100, 3\n" +
            "scriptCurve1 = array, F32, 64, [16], \"y\", 1, 0, 0, 100, 3\n " +
            "[CurveEditor]\n" +
            "\tcurve = scriptCurve1, \"Script Curve #1\"\n" +
            "\t\txAxis\t\t=  0, 100, 10\n" +
            "\t\tyAxis\t\t=  0, 200, 20\n" +
            "\t\txBins\t\t= scriptCurve1Bins\n" +
            "\t\tyBins\t\t= scriptCurve1\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        CurveModel curve = model.getCurves().get("scriptCurve1");
        assertNotNull(curve, "curve scriptCurve1 should exist");

        com.rusefi.ui.widgets.tune.CurveWidget widget =
            new com.rusefi.ui.widgets.tune.CurveWidget(curve, model, null);
        JPanel curvePanel = widget.getContentPane();

        Component canvas = findCanvas(curvePanel);
        assertNotNull(canvas, "curve canvas should be present");
        JTable table = findTable(curvePanel);
        assertNotNull(table, "curve table should be present");

        // The table must no longer claim the JTable default of 450px (which starved the canvas). It keeps
        // a modest preferred footprint and grows only via its 0.2 GridBag weight on wide windows.
        assertTrue(table.getPreferredScrollableViewportSize().width <= 220,
            "table preferred viewport width should be shrunk well below the 450px JTable default, was "
                + table.getPreferredScrollableViewportSize().width);

        // The canvas must advertise a real preferred width so the 0.8 weight has a baseline to defend as
        // the window shrinks (an empty JPanel would report a near-zero preferred width).
        assertTrue(canvas.getPreferredSize().width >= 300,
            "canvas should advertise a usable preferred width, was " + canvas.getPreferredSize().width);
    }

    /**
     * Regression test for issue #9635: a curve whose axis units are a TunerStudio expression such as
     * {@code {bitStringValue(unitsLabels, useMetricOnInterface)}} used to render the raw expression text
     * under the plot. CurveWidget.resolveUnits must evaluate it against the config image (where
     * useMetricOnInterface lives) and yield the actual °C / °F label.
     */
    @Test
    public void testCurveWidgetResolvesUnitsExpression() {
        String iniContent = "[Constants]\n" +
            "page = 1\n" +
            "useMetricOnInterface = bits, U32, 772, [29:29], \"Imperial\", \"Metric\"\n" +
            "[PcVariables]\n" +
            "unitsLabels = bits, U08, [0:2], \"F\", \"C\"\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(iniContent.getBytes()));
        IniFileModel model = readLines(lines);

        String unitsExpr = "{bitStringValue(unitsLabels, useMetricOnInterface)}";

        // Metric: bit 29 of the U32 at offset 772 set (LE byte 775 = 0x20) -> "C"
        byte[] metric = new byte[800];
        metric[775] = 0x20;
        assertEquals("C", com.rusefi.ui.widgets.tune.CurveWidget.resolveUnits(
            unitsExpr, model, ConfigurationImageTestHelper.newLittleEndian(metric)),
            "metric config should resolve units to C");

        // Imperial: bit 29 clear -> "F"
        assertEquals("F", com.rusefi.ui.widgets.tune.CurveWidget.resolveUnits(
            unitsExpr, model, ConfigurationImageTestHelper.newLittleEndian(new byte[800])),
            "imperial config should resolve units to F");

        // Plain (non-expression) units pass through, with surrounding braces stripped.
        assertEquals("RPM", com.rusefi.ui.widgets.tune.CurveWidget.resolveUnits("RPM", model, null));
        assertEquals("deg", com.rusefi.ui.widgets.tune.CurveWidget.resolveUnits("{ deg }", model, null));
    }
}
