package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.AxisModel;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.PanelModel;
import com.opensr5.ini.ReadoutModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.LinkManager;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.laf.GradientTitleBorder;
import com.rusefi.ui.util.UiUtils;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class CalibrationDialogWidgetTest {

    @Test
    void torqueLossCurveRequiresBothArraysInTheLoadedPage() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "rpm = array, U16, 4, [8], \"RPM\", 1, 0, 0, 20000, 0\n"
            + "loss = array, U16, 20, [8], \"Nm\", 0.1, 0, 0, 6553.5, 1\n"
            + "[CurveEditor]\ncurve = torqueLossCurve, \"Torque loss vs RPM\"\n"
            + "columnLabel = \"RPM\", \"Torque loss (Nm)\"\n"
            + "xAxis = 0, 8000, 9\nyAxis = 0, 120, 7\nxBins = rpm\nyBins = loss\n"
            + "[UserDefined]\ndialog = torqueLossDialog, \"Torque losses\", yAxis\npanel = torqueLossCurve\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "loss.ini", mock(IniFileMetaInfo.class));
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext(), new Node());
            try {
                for (int size : new int[]{4, 35}) {
                    widget.update("torqueLossDialog", ini, ConfigurationImageTestHelper.newLittleEndian(size));
                    assertNull(findTable(widget.getContentPane()));
                    assertNotNull(findLabel(widget.getContentPane(),
                        "Curve data is outside the loaded tune. Check the INI and reconnect."));
                }

                ConfigurationImage full = ConfigurationImageTestHelper.newLittleEndian(36);
                full.getByteBuffer(34, 2).putShort((short) 900);
                widget.update("torqueLossDialog", ini, full);
                JTable table = findTable(widget.getContentPane());
                assertEquals("90.0", table.getValueAt(7, 1));
                assertTrue(table.isCellEditable(7, 1));
            } finally {
                widget.destroy();
            }
        });
    }

    // The target table can have a load override on the same page as its pressure axis.
    @Test
    void changingLoadSourceRefreshesTheOpenTable() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "source = bits, U08, 0, [0:0], \"MAP\", \"TPS\"\n"
            + "load = array, U08, 1, [2], \"\", {source ? 1 : 0.145038}, 0, 0, 100, 2\n"
            + "rpm = array, U08, 3, [2], \"rpm\", 100, 0, 0, 8000, 0\n"
            + "targets = array, U08, 5, [2x2], \"afr\", 0.1, 0, 0, 25, 1\n"
            + "[TableEditor]\ntable = targetsTbl, targetsMap, \"Targets\", 1\n"
            + "xBins = rpm\nyBins = load\nzBins = targets\n"
            + "[UserDefined]\ndialog = targetsDialog, \"Targets\"\n"
            + "field = \"Override load\", source\npanel = targetsTbl\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "load.ini", mock(IniFileMetaInfo.class));
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext(), new Node());
            try {
                ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[]{0, 50, 100, 8, 12, 115, 115, 115, 115});
                widget.update("targetsDialog", ini, image);
                assertEquals("7.25", findTable(widget.getContentPane()).getValueAt(1, 0));
                JComboBox<?> selector = UiUtils.getAllComponents(widget.getContentPane()).stream()
                    .filter(JComboBox.class::isInstance).map(JComboBox.class::cast).findFirst().orElseThrow();
                selector.setSelectedItem("TPS");
                assertEquals(1, widget.getWorkingImage().getContent()[0]);
                JTable table = findTable(widget.getContentPane());
                assertEquals("50", table.getValueAt(1, 0), "TPS uses the stored percent directly");
                table.setValueAt("10", 1, 0);
                assertEquals(10, widget.getWorkingImage().getContent()[1]);
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void viewportRepaintsReuseDecorativeMosaic() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                JPanel viewport = widget.getViewportPane();
                viewport.setSize(600, 400);
                viewport.doLayout();
                BufferedImage target = new BufferedImage(600, 400, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = target.createGraphics();
                try {
                    viewport.paint(graphics);
                    int firstPaint = widget.getViewportBackgroundRenderCountForTests();
                    viewport.paint(graphics);
                    assertEquals(firstPaint, widget.getViewportBackgroundRenderCountForTests(),
                        "An unchanged viewport repaint should reuse its decorative mosaic");
                    viewport.setSize(620, 400);
                    viewport.doLayout();
                    viewport.paint(graphics);
                    assertEquals(firstPaint + 1, widget.getViewportBackgroundRenderCountForTests(),
                        "Resizing invalidates the cached mosaic");
                    int afterResize = widget.getViewportBackgroundRenderCountForTests();
                    JComponent frame = widget.getPanelFrame();
                    Rectangle originalFrameBounds = frame.getBounds();
                    frame.setBounds(originalFrameBounds.x + 1, originalFrameBounds.y,
                        originalFrameBounds.width, originalFrameBounds.height);
                    viewport.paint(graphics);
                    assertEquals(afterResize + 1, widget.getViewportBackgroundRenderCountForTests(),
                        "Changing frame bounds invalidates the cached unused-area mask");
                    frame.setBounds(originalFrameBounds);
                    viewport.paint(graphics);
                    assertEquals(afterResize + 2, widget.getViewportBackgroundRenderCountForTests(),
                        "Restoring frame bounds invalidates the cached unused-area mask");
                    afterResize = widget.getViewportBackgroundRenderCountForTests();
                    graphics.setClip(0, 0, 90, 80);
                    viewport.setBackground(new Color(20, 30, 40));
                    viewport.paint(graphics);
                    assertEquals(afterResize + 1, widget.getViewportBackgroundRenderCountForTests(),
                        "A small dirty clip after a background change uses the vector path");
                    int afterSmallClip = widget.getViewportBackgroundRenderCountForTests();
                    viewport.paint(graphics);
                    assertEquals(afterSmallClip + 1, widget.getViewportBackgroundRenderCountForTests(),
                        "Repeated small dirty clips keep using the vector path");
                    graphics.setClip(null);
                    viewport.paint(graphics);
                    assertEquals(afterSmallClip + 2, widget.getViewportBackgroundRenderCountForTests(),
                        "The next full paint rebuilds the cache with the new background");
                    int beforeTranslation = widget.getViewportBackgroundRenderCountForTests();
                    graphics.translate(17, 25);
                    viewport.paint(graphics);
                    viewport.paint(graphics);
                    assertEquals(beforeTranslation, widget.getViewportBackgroundRenderCountForTests(),
                        "Ordinary translated child painting reuses the device-aligned cache");
                    graphics.setTransform(new java.awt.geom.AffineTransform());
                    graphics.scale(1.25, 1.25);
                    graphics.translate(17, 25);
                    viewport.paint(graphics);
                    int afterScaledPaint = widget.getViewportBackgroundRenderCountForTests();
                    assertEquals(beforeTranslation + 1, afterScaledPaint,
                        "A fractional device phase gets its own raster");
                    viewport.paint(graphics);
                    assertEquals(afterScaledPaint, widget.getViewportBackgroundRenderCountForTests(),
                        "A fractional HiDPI transform builds once and then reuses its cache");
                } finally {
                    graphics.dispose();
                }
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void tallViewportCachesOnlyItsVisibleScrolledExtent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                JPanel dialogViewport = widget.getViewportPane();
                JViewport scrollingViewport = new JViewport();
                scrollingViewport.setView(dialogViewport);
                scrollingViewport.setExtentSize(new Dimension(400, 300));
                scrollingViewport.setViewSize(new Dimension(600, 5_000));
                scrollingViewport.setViewPosition(new Point(0, 1_200));
                scrollingViewport.setSize(400, 300);
                BufferedImage target = new BufferedImage(400, 300, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = target.createGraphics();
                try {
                    scrollingViewport.paint(graphics);
                    int firstPaint = widget.getViewportBackgroundRenderCountForTests();
                    assertTrue(firstPaint > 0, "A tall view should cache its visible viewport extent");
                    assertTrue(widget.getViewportBackgroundCachePixelsForTests() <= 400L * 300L,
                        "The raster is bounded by the visible JViewport extent, not the 5,000-pixel view");
                    assertTrue(widget.getViewportBackgroundCellRenderCountForTests() < 500,
                        "Raster work should be bounded by the visible viewport rather than the tall component");
                    scrollingViewport.paint(graphics);
                    assertEquals(firstPaint, widget.getViewportBackgroundRenderCountForTests(),
                        "The same scrolled extent reuses the raster");
                    scrollingViewport.setViewPosition(new Point(0, 1_500));
                    scrollingViewport.paint(graphics);
                    int scrolledPaint = widget.getViewportBackgroundRenderCountForTests();
                    assertEquals(firstPaint + 1, scrolledPaint,
                        "Scrolling rebuilds a bounded raster for the new visible logical origin");
                    scrollingViewport.paint(graphics);
                    assertEquals(scrolledPaint, widget.getViewportBackgroundRenderCountForTests(),
                        "Repainting after scrolling reuses the newly anchored raster");
                } finally {
                    graphics.dispose();
                }
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void translatedCacheBlitTracksCurrentIntegerDeviceOrigin() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget reused = new CalibrationDialogWidget(new UIContext());
            CalibrationDialogWidget fresh = new CalibrationDialogWidget(new UIContext());
            try {
                JPanel reusedViewport = reused.getViewportPane();
                JPanel freshViewport = fresh.getViewportPane();
                reusedViewport.setSize(400, 300);
                freshViewport.setSize(400, 300);
                reusedViewport.doLayout();
                freshViewport.doLayout();
                BufferedImage initial = paintAtTranslation(reusedViewport, 17, 25);
                BufferedImage reusedAtOffset = paintAtTranslation(reusedViewport, 21, 30);
                BufferedImage freshAtOffset = paintAtTranslation(freshViewport, 21, 30);
                assertNotEquals(Arrays.hashCode(initial.getRGB(0, 0, 500, 400, null, 0, 500)),
                    Arrays.hashCode(reusedAtOffset.getRGB(0, 0, 500, 400, null, 0, 500)),
                    "Different target positions should have different pixels");
                assertArrayEquals(reusedAtOffset.getRGB(0, 0, 500, 400, null, 0, 500),
                    freshAtOffset.getRGB(0, 0, 500, 400, null, 0, 500),
                    "A reused cache must match a fresh render at the same translated origin");
            } finally {
                reused.destroy();
                fresh.destroy();
            }
        });
    }

    @Test
    public void nonOpaqueViewportDoesNotFlattenMosaicOverTransparentTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                JPanel viewport = widget.getViewportPane();
                viewport.setOpaque(false);
                viewport.setSize(400, 300);
                viewport.doLayout();
                BufferedImage target = new BufferedImage(400, 300, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = target.createGraphics();
                try {
                    viewport.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                assertTrue(((target.getRGB(0, 0) >>> 24) & 0xff) < 255,
                    "A nonopaque viewport must preserve transparency outside its framed form");
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void fourKViewportReusesBoundedRaster() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                JPanel viewport = widget.getViewportPane();
                viewport.setSize(3_840, 2_160);
                viewport.doLayout();
                BufferedImage target = new BufferedImage(3_840, 2_160, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = target.createGraphics();
                try {
                    viewport.paint(graphics);
                    int firstPaint = widget.getViewportBackgroundRenderCountForTests();
                    assertTrue(widget.getViewportBackgroundCachePixelsForTests() <= 16_777_216L,
                        "4K cache remains within the physical-pixel cap");
                    viewport.paint(graphics);
                    assertEquals(firstPaint, widget.getViewportBackgroundRenderCountForTests(),
                        "An ordinary 4K viewport remains within the bounded raster limit");
                } finally {
                    graphics.dispose();
                }
            } finally {
                widget.destroy();
            }
        });
    }

    private static BufferedImage paintAtTranslation(JPanel viewport, int x, int y) {
        BufferedImage target = new BufferedImage(500, 400, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.translate(x, y);
            viewport.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    /** Issue #10352: dialog fields referencing individual gear voltages. */
    @Test
    public void arrayElementFields() throws Throwable {
        StringBuilder text = new StringBuilder("[Constants]\npage = 1\n"
            + "gearPositionVoltage = array, U16, 4, [7], \"V\", 0.001, 0, 0, 5, 3\n"
            + "[UserDefined]\ndialog = gearPositionDetectionVoltages, \"Gear central voltages\"\n");
        for (int i = 0; i < 7; i++) {
            text.append("field = \"Gear ").append(i).append("\", gearPositionVoltage[").append(i).append("]\n");
        }
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.US_ASCII))),
            "issue10352.ini", mock(IniFileMetaInfo.class));
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[20]);
        for (int i = 0; i < 7; i++) {
            image.getByteBuffer(4 + 2 * i, 2).putShort((short) (500 + 500 * i));
        }
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                widget.update(ini.getDialogs().get("gearPositionDetectionVoltages"), ini, image);
                JPanel content = widget.getContentPane();
                assertEquals(7, content.getComponentCount());
                for (int i = 0; i < 7; i++) {
                    JTextField editor = getTextFieldFromRow((JPanel) content.getComponent(i));
                    assertNotNull(editor, "Each gear voltage must have an editor");
                    assertEquals(0.5 + 0.5 * i, Double.parseDouble(editor.getText()), 0.0001);
                }
                // Edit every element, including both ends; compare all bytes so a wrong stride,
                // offset, or whole-array write cannot silently overwrite adjacent settings.
                byte[] expected = image.getContent().clone();
                for (int i = 0; i < 7; i++) {
                    JTextField editor = getTextFieldFromRow((JPanel) content.getComponent(i));
                    SettingFieldInput.type(editor, "4.125");
                    ConfigurationImageTestHelper.newLittleEndian(expected).getByteBuffer(4 + 2 * i, 2).putShort((short) 4125);
                    assertArrayEquals(expected, widget.getWorkingImage().getContent());
                }
                assertEquals(500, image.getByteBuffer(4, 2).getShort(), "Original image is unchanged");
            } finally {
                widget.destroy();
            }
        });
    }

    /**
     * "EFI Analytics ECU Definition files" 15.6.1.2 defines a dialog field as
     * <code>field = "Label", constant, { enabledExpression }, { visibleExpression }</code>: the
     * conditions are positional, and a field whose visible condition is false is "not just
     * disabled, but no longer visible". The trigger dialog uses <code>1, {condition}</code> so
     * only one of the cam and crank rows of the same pin is shown, and that one stays editable.
     */
    @Test
    public void onlyOneOfCamAndCrankRowsIsShown() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "twoStroke = bits, U08, 0, [0:0], \"Four Stroke\", \"Two Stroke\"\n"
            + "triggerInputPins1 = bits, U08, 1, [0:1], \"NONE\", \"PA1\", \"PA2\", \"PA3\"\n"
            + "[UserDefined]\ndialog = triggerInputs, \"Trigger Inputs\"\n"
            + "field = \"Cam Sensor (Primary channel)\", triggerInputPins1, 1, {twoStroke == 1}\n"
            + "field = \"Crank Sensor (Primary channel)\", triggerInputPins1, 1, { !(twoStroke == 1) }\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))),
            "camCrank.ini", mock(IniFileMetaInfo.class));
        DialogModel dialog = ini.getDialogs().get("triggerInputs");
        DialogModel.Field camField = dialog.getFields().get(0);
        assertNull(camField.getEnableExpression());
        assertEquals("{twoStroke == 1}", camField.getVisibleExpression());

        SwingUtilities.invokeAndWait(() -> {
            for (int twoStroke = 0; twoStroke <= 1; twoStroke++) {
                ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[]{(byte) twoStroke, 1});
                CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
                try {
                    widget.update(dialog, ini, image);
                    JPanel content = widget.getContentPane();
                    assertEquals(2, content.getComponentCount());
                    JPanel camRow = (JPanel) content.getComponent(0);
                    JPanel crankRow = (JPanel) content.getComponent(1);
                    assertEquals(twoStroke == 1, camRow.isVisible());
                    assertEquals(twoStroke == 0, crankRow.isVisible());
                    assertTrue(getComboBoxFromRow(camRow).isEnabled());
                    assertTrue(getComboBoxFromRow(crankRow).isEnabled());
                } finally {
                    widget.destroy();
                }
            }
        });
    }

    @Test
    public void activeReadoutControlsOutputDemand() {
        String channel = "issue10170TuningReadout";
        IniFileModel ini = mock(IniFileModel.class);
        DialogModel dialog = new DialogModel(
            "readouts", "Readouts",
            Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
            Collections.singletonList(ReadoutModel.ofRef(channel)), 1, Collections.emptyList(), null, null);
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());

        try {
            widget.update(dialog, ini, null);
            assertFalse(hasDemand(channel));
            widget.setActive(true);
            assertTrue(hasDemand(channel));
            widget.setActive(false);
            assertFalse(hasDemand(channel));
        } finally {
            widget.destroy();
        }
        widget.setActive(true);
        assertFalse(hasDemand(channel));
    }

    private static boolean hasDemand(String channel) {
        return SensorCentral.getInstance().getOutputChannelDemand().getChannels()
            .contains(channel.toLowerCase());
    }

    @Test
    public void testLayout() {
        // Mock IniFileModel
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        Map<String, DialogModel> dialogs = new HashMap<>();
        when(iniFileModel.getDialogs()).thenReturn(dialogs);

        // Setup panels
        List<PanelModel> panels = new ArrayList<>();
        // Vertical
        panels.add(new PanelModel("v1", "north", null, null));
        // Horizontal group
        panels.add(new PanelModel("h1", "west", null, null));
        panels.add(new PanelModel("h2", "center", null, null));
        panels.add(new PanelModel("h3", "east", null, null));
        // Vertical again
        panels.add(new PanelModel("v2", "south", null, null));
        // Mixed horizontal
        panels.add(new PanelModel("h4", "west", null, null));
        panels.add(new PanelModel("v3", "north", null, null));
        panels.add(new PanelModel("h5", "east", null, null));

        DialogModel mainDialog = new DialogModel("main", "Main", Collections.emptyList(), Collections.emptyList(), panels, null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        // [tag:panel_gap] the gaps between stacked panels are not panels
        Component[] components = java.util.Arrays.stream(content.getComponents())
            .filter(c -> !(c instanceof PanelGap)).toArray(Component[]::new);

        // Expecting:
        // 0: v1 (JPanel)
        // 1: horizontalPanel (JPanel)
        // 2: v2 (JPanel)
        // 3: h4 (in horizontalPanel)
        // 4: v3 (JPanel)
        // 5: h5 (in horizontalPanel)
        assertEquals(6, components.length, "Should have 6 top-level components");

        assertTrue(components[0] instanceof JPanel);
        assertEquals("v1", components[0].getName());

        assertTrue(components[1] instanceof JPanel);
        JPanel hPanel1 = (JPanel) components[1];
        assertEquals(3, hPanel1.getComponentCount(), "First horizontal panel should have 3 sub-panels");
        assertEquals("h1", hPanel1.getComponent(0).getName());
        assertEquals("h2", hPanel1.getComponent(1).getName());
        assertEquals("h3", hPanel1.getComponent(2).getName());
        assertTrue(hPanel1.getLayout() instanceof com.rusefi.ui.util.WrapLayout, "Should be wrap layout");

        assertTrue(components[2] instanceof JPanel);
        assertEquals("v2", components[2].getName());

        assertTrue(components[3] instanceof JPanel);
        JPanel hPanel2 = (JPanel) components[3];
        assertEquals(1, hPanel2.getComponentCount(), "Second horizontal panel should have 1 sub-panel");
        assertEquals("h4", hPanel2.getComponent(0).getName());

        assertTrue(components[4] instanceof JPanel);
        assertEquals("v3", components[4].getName());

        assertTrue(components[5] instanceof JPanel);
        JPanel hPanel3 = (JPanel) components[5];
        assertEquals(1, hPanel3.getComponentCount(), "Third horizontal panel should have 1 sub-panel");
        assertEquals("h5", hPanel3.getComponent(0).getName());
    }

    /** issue #10207. */
    @Test
    public void narrowBorderDialogPanelBounds() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        String longOption = "B18 VVT2 or Idle or Low Side output 2 or injector 8 with flyback protection";
        EnumIniField leftField = createEnumField("leftField", 0, longOption, "NONE");
        EnumIniField rightField = createEnumField("rightField", 1, longOption, "NONE");
        when(iniFileModel.findIniField("leftField")).thenReturn(java.util.Optional.of(leftField));
        when(iniFileModel.findIniField("rightField")).thenReturn(java.util.Optional.of(rightField));

        DialogModel leftDialog = new DialogModel("left", "Left",
            Collections.singletonList(new DialogModel.Field("leftField", "Output")),
            Collections.emptyList());
        DialogModel rightDialog = new DialogModel("right", "Right",
            Collections.singletonList(new DialogModel.Field("rightField", "Output")),
            Collections.emptyList());
        Map<String, DialogModel> dialogs = new HashMap<>();
        dialogs.put("left", leftDialog);
        dialogs.put("right", rightDialog);
        when(iniFileModel.getDialogs()).thenReturn(dialogs);

        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("left", "West", null, null));
        panels.add(new PanelModel("right", "East", null, null));
        DialogModel mainDialog = new DialogModel("main", "Main", Collections.emptyList(),
            Collections.emptyList(), panels, (String) null, "border");

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[2]));

        JPanel content = widget.getContentPane();
        content.setSize(600, 200);
        content.doLayout();
        BorderLayout layout = (BorderLayout) content.getLayout();
        Component west = layout.getLayoutComponent(BorderLayout.WEST);
        Component east = layout.getLayoutComponent(BorderLayout.EAST);

        assertFalse(west.getBounds().intersects(east.getBounds()),
            "Issue #10207: constrained edge panels must not overlap");
        assertTrue(west.getWidth() >= west.getMinimumSize().width);
        assertTrue(east.getWidth() >= east.getMinimumSize().width);
    }

    @Test
    public void testXAxisLayoutHint() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("p1", null, null, null));
        panels.add(new PanelModel("p2", null, null, null));

        // Dialog with xAxis layout hint
        DialogModel mainDialog = new DialogModel("main", "Main", new ArrayList<DialogModel.Field>(), new ArrayList<DialogModel.Command>(), panels, (String) null, "xAxis");

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        assertTrue(content.getLayout() instanceof BoxLayout);
        assertEquals(BoxLayout.X_AXIS, ((BoxLayout) content.getLayout()).getAxis(), "Top level should be horizontal");
        assertEquals(3, content.getComponentCount(), "two panels with a gap between them");
        assertInstanceOf(PanelGap.class, content.getComponent(1));
    }

    @Test
    public void testSubDialogTitleAndLayout() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        DialogModel subDialog = new DialogModel("sub", "Sub Dialog UI Name", new ArrayList<DialogModel.Field>(), new ArrayList<DialogModel.Command>(), new ArrayList<PanelModel>(), (String) null, "xAxis");
        Map<String, DialogModel> dialogs = new HashMap<>();
        dialogs.put("sub", subDialog);
        when(iniFileModel.getDialogs()).thenReturn(dialogs);

        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("sub", null, null, null));

        DialogModel mainDialog = new DialogModel("main", "Main", new ArrayList<DialogModel.Field>(), new ArrayList<DialogModel.Command>(), panels, (String) null, (String) null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        JPanel subPanel = (JPanel) content.getComponent(0);

        assertEquals("Sub Dialog UI Name", subPanel.getName());
        assertTrue(subPanel.getBorder() instanceof GradientTitleBorder);
        assertEquals("Sub Dialog UI Name", ((GradientTitleBorder) subPanel.getBorder()).getTitle());

        // [tag:panel_header] the layout hint applies below the panel's title line
        JPanel body = CalibrationDialogWidget.panelBody(subPanel);
        assertNotSame(subPanel, body);
        assertTrue(body.getLayout() instanceof BoxLayout);
        assertEquals(BoxLayout.X_AXIS, ((BoxLayout) body.getLayout()).getAxis(), "Sub-panel should be horizontal due to layout hint");
    }

    @Test
    public void testTableModelPanel() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        // Mock TableModel
        TableModel tableModel = new TableModel("table1", "map1", "Table Title",
                null, "X", "Y", "xBins", null, false, "yBins", null, false, "zBins",
                null, null, null, null);
        Map<String, TableModel> tables = new HashMap<>();
        tables.put("table1", tableModel);
        when(iniFileModel.getTables()).thenReturn(tables);
        when(iniFileModel.getTable("table1")).thenReturn(tableModel);

        // Mock Bins and Data fields
        ArrayIniField xBinsField = new ArrayIniField("xBins", 0, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");
        ArrayIniField yBinsField = new ArrayIniField("yBins", 4, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");
        ArrayIniField zBinsField = new ArrayIniField("zBins", 8, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");

        when(iniFileModel.findIniField("xBins")).thenReturn(java.util.Optional.of(xBinsField));
        when(iniFileModel.findIniField("yBins")).thenReturn(java.util.Optional.of(yBinsField));
        when(iniFileModel.findIniField("zBins")).thenReturn(java.util.Optional.of(zBinsField));

        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("table1", null, null, null));

        DialogModel mainDialog = new DialogModel("main", "Main", new ArrayList<DialogModel.Field>(), new ArrayList<DialogModel.Command>(), panels, (String) null, (String) null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[1000]);
        widget.update(mainDialog, iniFileModel, ci);

        JPanel content = widget.getContentPane();
        assertEquals(1, content.getComponentCount());
        JPanel tablePanel = (JPanel) content.getComponent(0);

        // [tag:panel_header] the table's title is on its panel's title line, not again in its toolbar
        assertEquals("Table Title", ((GradientTitleBorder) tablePanel.getBorder()).getTitle());
        for (Component c : UiUtils.getAllComponents(tablePanel)) {
            if (c instanceof JLabel && "Table Title".equals(((JLabel) c).getText())) {
                assertFalse(c.isVisible(), "the toolbar's title is hidden");
            }
        }
    }

    @Test
    public void testUpdateWithTableKey() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getDialogs()).thenReturn(Collections.emptyMap());

        // Mock TableModel
        TableModel tableModel = new TableModel("table1", "map1", "Table Title",
                null, "X", "Y", "xBins", null, false, "yBins", null, false, "zBins",
                null, null, null, null);
        when(iniFileModel.getTable("table1")).thenReturn(tableModel);

        // Mock Bins and Data fields
        ArrayIniField xBinsField = new ArrayIniField("xBins", 0, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");
        ArrayIniField yBinsField = new ArrayIniField("yBins", 4, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");
        ArrayIniField zBinsField = new ArrayIniField("zBins", 8, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1");

        when(iniFileModel.findIniField("xBins")).thenReturn(java.util.Optional.of(xBinsField));
        when(iniFileModel.findIniField("yBins")).thenReturn(java.util.Optional.of(yBinsField));
        when(iniFileModel.findIniField("zBins")).thenReturn(java.util.Optional.of(zBinsField));

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[1000]);
        widget.update("table1", iniFileModel, ci);

        JPanel content = widget.getContentPane();
        assertEquals(1, content.getComponentCount());
        JPanel tablePanel = (JPanel) content.getComponent(0);

        boolean foundLabel = false;
        for (Component c : tablePanel.getComponents()) {
            if (c instanceof JPanel) {
                for (Component sub : ((JPanel) c).getComponents()) {
                    if (sub instanceof JLabel && ((JLabel) sub).getText().equals("Table Title")) {
                        foundLabel = true;
                        break;
                    }
                }
            }
            if (foundLabel) break;
        }
        assertTrue(foundLabel, "Should find table title label when updating by key");
    }

    /** [tag:table_map3d_pages] "VE 3D view" is subMenu = veTableMap: the table's 3D map id. */
    @Test
    public void map3dIdOpensTheTableOnItsThreeDView() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        TableModel tableModel = new TableModel("table1", "map1", "Table Title",
                null, "X", "Y", "xBins", null, false, "yBins", null, false, "zBins",
                null, null, null, null);
        when(iniFileModel.getTables()).thenReturn(Collections.singletonMap("table1", tableModel));
        when(iniFileModel.getTable("table1")).thenReturn(tableModel);
        when(iniFileModel.findIniField("xBins")).thenReturn(java.util.Optional.of(
            new ArrayIniField("xBins", 0, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1")));
        when(iniFileModel.findIniField("yBins")).thenReturn(java.util.Optional.of(
            new ArrayIniField("yBins", 4, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1")));
        when(iniFileModel.findIniField("zBins")).thenReturn(java.util.Optional.of(
            new ArrayIniField("zBins", 8, FieldType.FLOAT, 1, 1, "unit", 1, "0", "100", "1")));
        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("map1", "South", null, null));
        DialogModel dialog3d = new DialogModel("dialog3d", "Table 3D", new ArrayList<DialogModel.Field>(),
            new ArrayList<DialogModel.Command>(), panels, (String) null, (String) null);
        when(iniFileModel.getDialogs()).thenReturn(Collections.singletonMap("dialog3d", dialog3d));
        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[1000]);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("map1", iniFileModel, ci);
        assertTrue(segment(widget.getContentPane(), "3D").isSelected(), "the menu's 3D view opens on 3D");
        assertTrue(new CalibrationPanelKey("map1").isSupported(iniFileModel));

        widget.update("table1", iniFileModel, ci);
        assertTrue(segment(widget.getContentPane(), "Table").isSelected(), "the table itself opens on the grid");

        widget.update(dialog3d, iniFileModel, ci);
        assertTrue(segment(widget.getContentPane(), "3D").isSelected(), "panel = map1 shows the 3D view");
    }

    private static JToggleButton segment(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JToggleButton && text.equals(((JToggleButton) component).getText())) {
                return (JToggleButton) component;
            }
            if (component instanceof Container) {
                JToggleButton found = segment((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * LTFT trims live on TS page 0x0200, outside the main settings image: the table must show
     * the values read from that page, read-only, not main-page bytes at the trim offsets.
     */
    @Test
    public void tableOnSecondaryPageReadsItsOwnPage() {
        IniFileModel iniFileModel = ltftTableIni();
        ConfigurationImage mainPage = ltftMainPage();
        byte[] mainBefore = mainPage.getContent().clone();
        List<int[]> requests = new ArrayList<>();

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((pageIndex, offset, size, onResult) -> {
            requests.add(new int[]{pageIndex, offset, size});
            ConfigurationImage trims = ConfigurationImageTestHelper.newLittleEndian(new byte[size]);
            trims.getByteBuffer(0, 4).putFloat(0.125f);
            onResult.accept(trims.getContent());
        });
        try {
            widget.update("ltftBank1Tbl", iniFileModel, mainPage);

            assertEquals(1, requests.size());
            assertArrayEquals(new int[]{0x0200, 0, 4}, requests.get(0));
            JTable table = findTable(widget.getContentPane());
            assertNotNull(table, "LTFT table should be rendered");
            assertEquals("12.5", table.getValueAt(0, 1));
            assertFalse(table.isCellEditable(0, 1), "Secondary-page table must be read-only");
            assertArrayEquals(mainBefore, widget.getWorkingImage().getContent(), "Main page untouched");
        } finally {
            widget.destroy();
        }
    }

    @Test
    public void tableOnSecondaryPageUsesAxesFromThatPage() {
        IniFileModel ini = ltftTableIni();
        ArrayIniField x = new ArrayIniField("veRpmBins", 100, FieldType.FLOAT, 1, 1, "RPM", 1, "0", "18000", "0");
        ArrayIniField y = new ArrayIniField("veLoadBins", 8, FieldType.FLOAT, 1, 1, "kPa", 1, "0", "650", "0");
        y.setPageIndex(0x0200);
        when(ini.findIniField("veRpmBins")).thenReturn(java.util.Optional.of(x));
        when(ini.findIniField("veLoadBins")).thenReturn(java.util.Optional.of(y));
        ConfigurationImage main = ltftMainPage();
        AtomicReference<int[]> request = new AtomicReference<>();
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((page, offset, size, onResult) -> {
            request.set(new int[]{page, offset, size});
            byte[] data = new byte[size];
            ConfigurationImage secondary = ConfigurationImageTestHelper.newLittleEndian(data);
            secondary.getByteBuffer(0, 4).putFloat(0.125f);
            secondary.getByteBuffer(4, 4).putFloat(2500);
            secondary.getByteBuffer(8, 4).putFloat(40);
            onResult.accept(data);
        });
        try {
            widget.update("ltftBank1Tbl", ini, main);

            assertArrayEquals(new int[]{0x0200, 0, 12}, request.get());
            JTable table = findTable(widget.getContentPane());
            assertEquals("650", table.getColumnName(1));
            assertEquals("40", table.getValueAt(0, 0));
            assertEquals("12.5", table.getValueAt(0, 1));
        } finally {
            widget.destroy();
        }
    }

    /** [tag:image_byte_order] secondary page bytes are in the byte order declared by the controller's ini */
    @Test
    public void tableOnSecondaryPageOfBigEndianController() {
        IniFileModel iniFileModel = ltftTableIni();
        when(iniFileModel.getByteOrder()).thenReturn(ByteOrder.BIG_ENDIAN);
        ConfigurationImage mainPage = new ConfigurationImage(new byte[200], ByteOrder.BIG_ENDIAN);
        mainPage.getByteBuffer(100, 4).putFloat(650);
        mainPage.getByteBuffer(104, 4).putFloat(10);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((pageIndex, offset, size, onResult) -> {
            ConfigurationImage trims = new ConfigurationImage(new byte[size], ByteOrder.BIG_ENDIAN);
            trims.getByteBuffer(0, 4).putFloat(0.125f);
            onResult.accept(trims.getContent());
        });
        try {
            widget.update("ltftBank1Tbl", iniFileModel, mainPage);

            JTable table = findTable(widget.getContentPane());
            assertNotNull(table, "LTFT table should be rendered");
            assertEquals("12.5", table.getValueAt(0, 1));
        } finally {
            widget.destroy();
        }
    }

    @Test
    public void tableOnSecondaryPageWithoutEcuShowsNoValues() {
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((pageIndex, offset, size, onResult) -> onResult.accept(null));
        try {
            widget.update("ltftBank1Tbl", ltftTableIni(), ltftMainPage());

            JTable table = findTable(widget.getContentPane());
            assertNotNull(table);
            assertEquals(0, table.getRowCount(), "No main-page bytes may be shown as trims");
            assertNotNull(findLabel(widget.getContentPane(), "Connect to the ECU to view this table"));
        } finally {
            widget.destroy();
        }
    }

    @Test
    public void curveOnSecondaryPageReadsItsOwnPageAndResolvesHeader() {
        IniFileModel ini = mock(IniFileModel.class);
        CurveModel curve = new CurveModel("secondVeBias", "Second VE blend bias",
            "{bitStringValue(axisLabels, blendParameter)}", "bias %",
            new AxisModel(0, 100, 8), new AxisModel(0, 100, 8), "blendBins", "blendValues");
        when(ini.getDialogs()).thenReturn(Collections.emptyMap());
        when(ini.getCurves()).thenReturn(Collections.singletonMap("secondVeBias", curve));
        ArrayIniField x = new ArrayIniField("blendBins", 580, FieldType.INT16, 1, 8, "", 0.1, "-3200", "3200", "1");
        ArrayIniField y = new ArrayIniField("blendValues", 596, FieldType.UINT8, 1, 8, "%", 0.5, "0", "100", "1");
        x.setPageIndex(0x0300);
        y.setPageIndex(0x0300);
        EnumIniField selector = new EnumIniField("blendParameter", 579, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(Map.of(0, "Zero", 1, "Input")), 0, 5);
        selector.setPageIndex(0x0300);
        EnumIniField labels = mock(EnumIniField.class);
        when(labels.getEnums()).thenReturn(new EnumIniField.EnumKeyValueMap(Map.of(0, "Off", 1, "TPS")));
        when(ini.findIniField("blendBins")).thenReturn(java.util.Optional.of(x));
        when(ini.findIniField("blendValues")).thenReturn(java.util.Optional.of(y));
        when(ini.findIniField("blendParameter")).thenReturn(java.util.Optional.of(selector));
        when(ini.findIniField("axisLabels")).thenReturn(java.util.Optional.of(labels));
        ConfigurationImage main = ConfigurationImageTestHelper.newLittleEndian(620);
        main.getByteBuffer(580, 2).putShort((short) 16384);
        byte[] before = main.getContent().clone();
        List<int[]> requests = new ArrayList<>();

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((page, offset, size, onResult) -> {
            requests.add(new int[]{page, offset, size});
            byte[] secondary = new byte[size];
            secondary[0] = 1;
            ConfigurationImageTestHelper.newLittleEndian(secondary).getByteBuffer(1, 2).putShort((short) 100);
            onResult.accept(secondary);
        });
        try {
            widget.update("secondVeBias", ini, main);
            JTable table = findTable(widget.getContentPane());
            assertNotNull(table);
            assertEquals("10.0", table.getValueAt(0, 0));
            assertEquals("TPS", table.getColumnName(0));
            assertFalse(table.isCellEditable(0, 0));
            table.setValueAt("42", 0, 0);
            assertEquals("10.0", table.getValueAt(0, 0));
            assertEquals(1, requests.size());
            assertArrayEquals(new int[]{0x0300, 579, 25}, requests.get(0));
            assertArrayEquals(before, widget.getWorkingImage().getContent());

            // [tag:image_byte_order] the same page as sent by a big-endian controller: 0x0064 = 100
            when(ini.getByteOrder()).thenReturn(ByteOrder.BIG_ENDIAN);
            widget.setPageReaderForUnitTest((page, offset, size, onResult) -> {
                byte[] secondary = new byte[size];
                secondary[2] = 100;
                onResult.accept(secondary);
            });
            widget.update("secondVeBias", ini, new ConfigurationImage(620, ByteOrder.BIG_ENDIAN));
            assertEquals("10.0", findTable(widget.getContentPane()).getValueAt(0, 0));
        } finally {
            widget.destroy();
        }
    }

    @Test
    public void curveOnSecondaryPageWithoutEcuShowsNoMainPageValues() {
        IniFileModel ini = mock(IniFileModel.class);
        CurveModel curve = new CurveModel("remote", "Remote", "X", "Y",
            new AxisModel(0, 100, 2), new AxisModel(0, 100, 2), "x", "y");
        when(ini.getDialogs()).thenReturn(Collections.emptyMap());
        when(ini.getCurves()).thenReturn(Collections.singletonMap("remote", curve));
        ArrayIniField x = new ArrayIniField("x", 4, FieldType.INT16, 1, 1, "", 1, "0", "100", "0");
        ArrayIniField y = new ArrayIniField("y", 6, FieldType.INT16, 1, 1, "", 1, "0", "100", "0");
        x.setPageIndex(0x0300);
        y.setPageIndex(0x0300);
        when(ini.findIniField("x")).thenReturn(java.util.Optional.of(x));
        when(ini.findIniField("y")).thenReturn(java.util.Optional.of(y));
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.setPageReaderForUnitTest((page, offset, size, onResult) -> onResult.accept(null));
        try {
            widget.update("remote", ini, ConfigurationImageTestHelper.newLittleEndian(20));
            assertNull(findTable(widget.getContentPane()));
            assertNotNull(findLabel(widget.getContentPane(), "Connect to the ECU to view this curve"));
        } finally {
            widget.destroy();
        }
    }

    @Test
    public void readoutLabelsResolveFunctionsAndHideUnresolvedFunctions() {
        IniFileModel ini = mock(IniFileModel.class);
        EnumIniField selector = new EnumIniField("selector", 4, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(Map.of(0, "Off", 1, "On")), 0, 0);
        EnumIniField labels = mock(EnumIniField.class);
        when(labels.getEnums()).thenReturn(new EnumIniField.EnumKeyValueMap(Map.of(0, "Off", 1, "Input")));
        when(ini.findIniField("selector")).thenReturn(java.util.Optional.of(selector));
        when(ini.findIniField("labels")).thenReturn(java.util.Optional.of(labels));
        String conditional = "{selector ? bitStringValue(labels, selector) : bitStringValue(labels, 0)}";
        String missing = "{bitStringValue(missingLabels, selector)}";
        ReadoutModel resolved = new ReadoutModel("input", conditional, conditional,
            null, null, null, null, null, null, 1, 0);
        ReadoutModel unresolved = new ReadoutModel("other", missing, "",
            null, null, null, null, null, null, 1, 0);
        DialogModel dialog = new DialogModel("readouts", "Readouts", Collections.emptyList(), Collections.emptyList(),
            Collections.emptyList(), Collections.emptyList(), Arrays.asList(resolved, unresolved), 2,
            Collections.emptyList(), null, null);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(8);
        image.getContent()[4] = 1;
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        try {
            widget.update(dialog, ini, image);
            assertNotNull(findLabel(widget.getContentPane(), "Input"));
            assertNull(findLabel(widget.getContentPane(), conditional));
            assertNull(findLabel(widget.getContentPane(), missing));
        } finally {
            widget.destroy();
        }
    }

    private static IniFileModel ltftTableIni() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getDialogs()).thenReturn(Collections.emptyMap());

        TableModel tableModel = new TableModel("ltftBank1Tbl", "ltftBank1Map", "Long Term Fuel Trim Bank 1",
                null, "RPM", "Load", "veRpmBins", null, true, "veLoadBins", null, true, "ltft_table_bank1",
                null, null, null, null);
        when(iniFileModel.getTable("ltftBank1Tbl")).thenReturn(tableModel);

        ArrayIniField xBinsField = new ArrayIniField("veRpmBins", 100, FieldType.FLOAT, 1, 1, "RPM", 1, "0", "18000", "0");
        ArrayIniField yBinsField = new ArrayIniField("veLoadBins", 104, FieldType.FLOAT, 1, 1, "kPa", 1, "0", "650", "0");
        ArrayIniField ltftField = new ArrayIniField("ltft_table_bank1", 0, FieldType.FLOAT, 1, 1, "%", 100, "-35", "35", "1");
        ltftField.setPageIndex(0x0200);
        when(iniFileModel.findIniField("veRpmBins")).thenReturn(java.util.Optional.of(xBinsField));
        when(iniFileModel.findIniField("veLoadBins")).thenReturn(java.util.Optional.of(yBinsField));
        when(iniFileModel.findIniField("ltft_table_bank1")).thenReturn(java.util.Optional.of(ltftField));
        return iniFileModel;
    }

    private static ConfigurationImage ltftMainPage() {
        // main settings page: an unrelated setting happens to occupy the trim's offset
        ConfigurationImage mainPage = ConfigurationImageTestHelper.newLittleEndian(new byte[200]);
        mainPage.getByteBuffer(0, 4).putFloat(50.0f);
        mainPage.getByteBuffer(100, 4).putFloat(650);
        mainPage.getByteBuffer(104, 4).putFloat(10);
        return mainPage;
    }

    private static JLabel findLabel(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel && text.equals(((JLabel) component).getText())) {
                return (JLabel) component;
            }
            if (component instanceof Container) {
                JLabel nested = findLabel((Container) component, text);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static JTable findTable(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JTable) {
                return (JTable) component;
            }
            if (component instanceof Container) {
                JTable nested = findTable((Container) component);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Test
    public void testCommandButtonAndPanelTitle() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        // Sub-dialog with commands and NO UI name (but a key)
        List<DialogModel.Command> commands = new ArrayList<>();
        commands.add(new DialogModel.Command("Spark #1", "cmd_test_spk1"));

        // Use key "testSpark" and uiName "" (empty string) to mimic "dialog = testSpark, """
        DialogModel subDialog = new DialogModel("testSpark", "", Collections.emptyList(), commands, new ArrayList<>(), null);
        Map<String, DialogModel> dialogs = new HashMap<>();
        dialogs.put("testSpark", subDialog);
        when(iniFileModel.getDialogs()).thenReturn(dialogs);

        // Main dialog with the panel
        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("testSpark", null, null, null));
        DialogModel mainDialog = new DialogModel("main", "Main", Collections.emptyList(), Collections.emptyList(), panels, null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        assertEquals(1, content.getComponentCount());
        JPanel panelWidget = (JPanel) content.getComponent(0);

        assertEquals("testSpark", panelWidget.getName());
        assertNull(panelWidget.getBorder(), "An explicitly empty UI title must not display the internal key");

        // Check command button
        boolean foundButton = false;
        for (Component c : panelWidget.getComponents()) {
            if (c instanceof JPanel) {
                for (Component sub : ((JPanel) c).getComponents()) {
                    if (sub instanceof JButton && ((JButton) sub).getText().equals("Spark #1")) {
                        foundButton = true;
                        break;
                    }
                }
            }
            if (foundButton) break;
        }
        assertTrue(foundButton, "Should find command button 'Spark #1'");
    }

    @Test
    public void testIsCheckboxEnum() {
        assertCheckbox("No", "Yes", true);
        assertCheckbox("Yes", "No", true);
        assertCheckbox("Disabled", "Enabled", true);
        assertCheckbox("Enabled", "Disabled", true);

        assertCheckbox("false", "true", false);
        assertCheckbox("No", "Maybe", false);
        assertCheckbox("No", "Yes", "Third", false);
    }

    private void assertCheckbox(String v1, String v2, boolean expected) {
        EnumIniField field = createEnumField(v1, v2);
        assertEquals(expected, CalibrationFieldFactory.isCheckboxEnum(field), "Values: " + v1 + ", " + v2);
    }

    private void assertCheckbox(String v1, String v2, String v3, boolean expected) {
        EnumIniField field = createEnumField(v1, v2, v3);
        assertEquals(expected, CalibrationFieldFactory.isCheckboxEnum(field), "Values: " + v1 + ", " + v2 + ", " + v3);
    }

    private EnumIniField createEnumField(String... values) {
        return createEnumField("test", 0, values);
    }

    private EnumIniField createEnumField(String name, int offset, String... values) {
        Map<Integer, String> map = new HashMap<>();
        for (int i = 0; i < values.length; i++) {
            map.put(i, values[i]);
        }
        EnumIniField.EnumKeyValueMap enumMap = new EnumIniField.EnumKeyValueMap(map);
        return new EnumIniField(name, offset, FieldType.INT8, enumMap, 0, 0);
    }

    @Test
    public void testBackgroundColor() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        // Field starting with # should be blue
        com.opensr5.ini.field.StringIniField blueField = new com.opensr5.ini.field.StringIniField("blue", 0, 10);
        when(iniFileModel.findIniField("blue")).thenReturn(java.util.Optional.of(blueField));

        // Field starting with ! should be red
        com.opensr5.ini.field.StringIniField redField = new com.opensr5.ini.field.StringIniField("red", 10, 10);
        when(iniFileModel.findIniField("red")).thenReturn(java.util.Optional.of(redField));

        // Normal field
        com.opensr5.ini.field.StringIniField normalField = new com.opensr5.ini.field.StringIniField("normal", 20, 10);
        when(iniFileModel.findIniField("normal")).thenReturn(java.util.Optional.of(normalField));

        List<DialogModel.Field> fields = new ArrayList<>();
        fields.add(new DialogModel.Field("blue", "Blue Label"));
        fields.add(new DialogModel.Field("red", "Red Label"));
        fields.add(new DialogModel.Field("normal", "Normal Label"));

        DialogModel mainDialog = new DialogModel("main", "Main", fields, Collections.emptyList());

        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[100]);
        // Set values in image
        System.arraycopy("#blue".getBytes(), 0, ci.getContent(), 0, 5);
        System.arraycopy("!red".getBytes(), 0, ci.getContent(), 10, 4);
        System.arraycopy("normal".getBytes(), 0, ci.getContent(), 20, 6);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, ci);

        JPanel content = widget.getContentPane();
        assertEquals(3, content.getComponentCount());

        // Helper to find JTextField in a row
        java.util.function.Function<JPanel, JTextField> getTextField = row -> {
            for (Component c : row.getComponents()) {
                if (c instanceof JTextField) return (JTextField) c;
            }
            return null;
        };

        JTextField blueTF = getTextField.apply((JPanel) content.getComponent(0));
        assertNotNull(blueTF);
        assertEquals(Color.BLUE, blueTF.getBackground());
        assertEquals(Color.WHITE, blueTF.getForeground());

        JTextField redTF = getTextField.apply((JPanel) content.getComponent(1));
        assertNotNull(redTF);
        assertEquals(Color.RED, redTF.getBackground());
        assertEquals(Color.WHITE, redTF.getForeground());

        JTextField normalTF = getTextField.apply((JPanel) content.getComponent(2));
        assertNotNull(normalTF);
        // Default background varies by LAF, but it shouldn't be Blue or Red
        assertNotEquals(Color.BLUE, normalTF.getBackground());
        assertNotEquals(Color.RED, normalTF.getBackground());
    }

    @Test
    public void testEnumBackgroundColor() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        // Enum field starting with ! should be red
        Map<Integer, String> enumMap = new HashMap<>();
        enumMap.put(0, "!Red Option");
        enumMap.put(1, "Normal Option");
        EnumIniField redEnumField = new EnumIniField("redEnum", 0, FieldType.INT8, new EnumIniField.EnumKeyValueMap(enumMap), 0, 0);
        when(iniFileModel.findIniField("redEnum")).thenReturn(java.util.Optional.of(redEnumField));

        List<DialogModel.Field> fields = new ArrayList<>();
        fields.add(new DialogModel.Field("redEnum", "Red Enum Label"));

        DialogModel mainDialog = new DialogModel("main", "Main", fields, Collections.emptyList());

        ConfigurationImage ci = ConfigurationImageTestHelper.newLittleEndian(new byte[100]);
        ci.getContent()[0] = 0; // Select the "!Red Option"

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, ci);

        JPanel content = widget.getContentPane();
        JPanel row = (JPanel) content.getComponent(0);
        JComboBox comboBox = null;
        for (Component c : row.getComponents()) {
            if (c instanceof JComboBox) {
                comboBox = (JComboBox) c;
                break;
            }
        }

        assertNotNull(comboBox);
        assertEquals(Color.RED, comboBox.getBackground());
        assertEquals(Color.WHITE, comboBox.getForeground());
    }

    @Test
    public void testGridIndicatorsHaveFixedWidth() {
        IndicatorModel indicator = new IndicatorModel("{value}",
            "A very long disabled indicator label", "A very long enabled indicator label",
            "white", "black", "green", "black");
        IndicatorPanel panel = new IndicatorPanel(Collections.singletonList(indicator), mock(IniFileModel.class), 2);

        assertEquals(IndicatorPanel.GRID_INDICATOR_WIDTH,
            panel.getPanel().getComponent(0).getPreferredSize().width);
    }

    @Test
    public void testLongComboIsWidthLimited() {
        String longOption = "B18 VVT2 or Idle or Low Side output 2 or injector 8 with flyback protection";
        EnumIniField field = createEnumField(longOption, "NONE");
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[1]);
        JPanel row = CalibrationFieldFactory.createFieldRow(
            new DialogModel.Field("test", "Output"), field, image, image.clone());

        JComboBox<?> combo = null;
        for (Component component : row.getComponents()) {
            if (component instanceof JComboBox) {
                combo = (JComboBox<?>) component;
                break;
            }
        }
        assertNotNull(combo);
        assertEquals(CalibrationFieldFactory.MAX_FIELD_EDITOR_WIDTH, combo.getPreferredSize().width);
        assertEquals(0, combo.getMinimumSize().width);
        assertEquals(longOption, combo.getToolTipText());
    }

    @Test
    public void testComboEditorsShareWidth() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        Map<Integer, String> shortValues = new HashMap<>();
        shortValues.put(0, "Off");
        shortValues.put(1, "On");
        EnumIniField shortField = new EnumIniField("short", 0, FieldType.INT8,
            new EnumIniField.EnumKeyValueMap(shortValues), 0, 0);

        Map<Integer, String> longValues = new HashMap<>();
        longValues.put(0, "NONE");
        longValues.put(1, "B18 VVT2 or Idle or Low Side output 2");
        EnumIniField longField = new EnumIniField("long", 1, FieldType.INT8,
            new EnumIniField.EnumKeyValueMap(longValues), 0, 0);

        when(iniFileModel.findIniField("short")).thenReturn(java.util.Optional.of(shortField));
        when(iniFileModel.findIniField("long")).thenReturn(java.util.Optional.of(longField));

        DialogModel dialog = new DialogModel("main", "Main", Arrays.asList(
            new DialogModel.Field("short", "Short"),
            new DialogModel.Field("long", "Long")), Collections.emptyList());

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[2]));

        JComboBox<?> shortCombo = getComboBoxFromRow((JPanel) widget.getContentPane().getComponent(0));
        JComboBox<?> longCombo = getComboBoxFromRow((JPanel) widget.getContentPane().getComponent(1));
        assertNotNull(shortCombo);
        assertNotNull(longCombo);
        int expectedWidth = CalibrationFieldFactory.getFieldEditorPreferredWidth(dialog.getFields().get(1), longField, "");
        assertEquals(expectedWidth, shortCombo.getPreferredSize().width);
        assertEquals(expectedWidth, longCombo.getPreferredSize().width);
    }

    @Test
    public void testTextAndComboEditorsShareWidth() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        Map<Integer, String> enumValues = new HashMap<>();
        enumValues.put(0, "NONE");
        enumValues.put(1, "B18 VVT2 or Idle or Low Side output 2");
        EnumIniField enumField = new EnumIniField("mode", 0, FieldType.INT8,
            new EnumIniField.EnumKeyValueMap(enumValues), 0, 0);
        com.opensr5.ini.field.StringIniField textField =
            new com.opensr5.ini.field.StringIniField("value", 1, 4);

        when(iniFileModel.findIniField("mode")).thenReturn(java.util.Optional.of(enumField));
        when(iniFileModel.findIniField("value")).thenReturn(java.util.Optional.of(textField));

        DialogModel dialog = new DialogModel("main", "Main", Arrays.asList(
            new DialogModel.Field("mode", "Mode"),
            new DialogModel.Field("value", "Value")), Collections.emptyList());

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[5]));

        JComboBox<?> combo = getComboBoxFromRow((JPanel) widget.getContentPane().getComponent(0));
        JTextField text = getTextFieldFromRow((JPanel) widget.getContentPane().getComponent(1));
        assertNotNull(combo);
        assertNotNull(text);
        assertEquals(combo.getPreferredSize().width, text.getPreferredSize().width);
    }

    @Test
    public void testCopiedFieldTextUsesDisplayedLabelAndValue() {
        assertEquals("SD card logging: enabled",
            CalibrationFieldFactory.copiedFieldText("SD card logging", "enabled"));
    }

    @Test
    public void testPinoutButton() {
        EnumIniField field = createEnumField("B16 Low Side output 4", "NONE");
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[1]);
        AtomicReference<String> selectedPin = new AtomicReference<>();
        JPanel row = CalibrationFieldFactory.createFieldRow(
            new DialogModel.Field("injectionPins1", "Injection Output 1"),
            field, image, image.clone(), null, selectedPin::set);

        JButton button = getButtonFromRow(row);
        assertNotNull(button);
        assertTrue(button.getIcon() instanceof com.rusefi.ui.widgets.ConnectorIcon, "A connector icon, not a cryptic letter");
        assertEquals(CalibrationFieldFactory.PINOUT_BUTTON_TEXT, button.getText(), "Named, since the icon alone was unclear");
        JComboBox<?> pinCombo = getComboBoxFromRow(row);
        assertEquals(pinCombo.getPreferredSize().height, button.getPreferredSize().height,
            "As tall as the drop-down beside it");
        assertEquals(button.getPreferredSize(), button.getMaximumSize(), "The row's layout cannot stretch it");
        assertEquals(CalibrationFieldFactory.SHOW_ON_CONNECTOR, button.getAccessibleContext().getAccessibleName());
        assertEquals("Show B16 Low Side output 4 on its connector (opens Pinout)", button.getToolTipText(),
            "The tooltip names the pin and what happens");
        assertTrue(button.isEnabled());
        button.doClick();
        assertEquals("B16 Low Side output 4", selectedPin.get());

        JComboBox<?> combo = getComboBoxFromRow(row);
        assertNotNull(combo);
        combo.setSelectedItem("NONE");
        assertFalse(button.isEnabled());
        assertEquals("Choose a pin to show it on its connector", button.getToolTipText());
        button.setEnabled(true);
        assertFalse(button.isEnabled());
        selectedPin.set(null);
        button.doClick();
        assertNull(selectedPin.get());

        combo.setSelectedItem("B16 Low Side output 4");
        assertTrue(button.isEnabled());

        JPanel nonPinRow = CalibrationFieldFactory.createFieldRow(
            new DialogModel.Field("algorithm", "Algorithm"),
            field, image, image.clone(), null, selectedPin::set);
        assertNull(getButtonFromRow(nonPinRow));
    }

    @Test
    public void testLongFieldLabelWrapsToTwoRows() {
        String text = "Use absolute fuel pressure for dead time calculation";
        com.opensr5.ini.field.StringIniField field =
            new com.opensr5.ini.field.StringIniField("test", 0, 10);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[10]);
        JPanel row = CalibrationFieldFactory.createFieldRow(
            new DialogModel.Field("test", text), field, image, image.clone(), null, null, 200);

        JLabel label = getLabelFromRow(row);
        assertNotNull(label);
        assertTrue(label.getText().startsWith("<html>"));
        assertEquals(text, label.getToolTipText());
        int lineHeight = label.getFontMetrics(label.getFont()).getHeight();
        assertTrue(label.getPreferredSize().height > lineHeight);
        assertTrue(label.getPreferredSize().height <= lineHeight * 2);
    }

    @Test
    public void boostHelpCardShowsSelectedPressureUnits() throws Throwable {
        String units = "{bitStringValue(pressureUnitsLabels, useMetricOnInterface)}";
        String text = "[Constants]\npage = 1\n"
            + "useMetricOnInterface = bits, U08, 0, [1:1], \"Imperial\", \"Metric\"\n"
            + "minimumBoostClosedLoopMap = scalar, U16, 2, " + units + ", 1, 0, 0, 650, 0\n"
            + "[PcVariables]\npressureUnitsLabels = bits, U08, [0:2], \"psi\", \"kPa\"\n"
            + "[SettingContextHelp]\nminimumBoostClosedLoopMap = \"Minimum MAP before closed loop boost is enabled. "
            + "Use to prevent misbehavior upon entering boost.\"\n; SettingContextHelpEnd\n"
            + "[UserDefined]\ndialog = boostPidDialog, \"Boost control PID\"\n"
            + "field = \"Enable closed loop above\", minimumBoostClosedLoopMap\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))),
            "issue10931.ini", mock(IniFileMetaInfo.class));
        assertBoostHelpUnits(ini, true, "kPa");
        assertBoostHelpUnits(ini, false, "psi");
    }

    private static void assertBoostHelpUnits(IniFileModel ini, boolean metric, String expected) throws Exception {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(4);
        if (metric) {
            image.getContent()[0] = 1 << 1;
        }

        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                widget.update(ini.getDialogs().get("boostPidDialog"), ini, image);
                JComponent row = SettingHelpCard.findRow(findComponentByName(widget.getContentPane(), "settingHelpName"));
                assertNotNull(row);
                SettingHelpCard.Help help = (SettingHelpCard.Help) row.getClientProperty(SettingHelpCard.KEY);
                JComponent card = SettingHelpCard.createCard(help, true, () -> { });
                JLabel label = (JLabel) findComponentByName(card, "settingHelpUnits");
                assertNotNull(label);
                assertEquals(expected, label.getText());
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void testSettingHelpIsShownBesideField() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getTooltips()).thenReturn(Collections.singletonMap(
            "helpedField", "First line\\nSecond line https://rusefi.com/docs"));

        com.opensr5.ini.field.StringIniField iniField =
            new com.opensr5.ini.field.StringIniField("helpedField", 0, 10);
        when(iniFileModel.findIniField("helpedField")).thenReturn(java.util.Optional.of(iniField));

        DialogModel dialog = new DialogModel("main", "Main",
            Collections.singletonList(new DialogModel.Field("helpedField", "Helped field")),
            Collections.emptyList());

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[10]));

        // no ? icon: the underlined name opens the help card, and so does F1 in the field
        assertNull(findButtonByName(widget.getContentPane(), "settingHelpButton"));
        JComponent name = findComponentByName(widget.getContentPane(), "settingHelpName");
        assertTrue(name instanceof CalibrationFieldFactory.HelpNameLabel);
        assertEquals(Cursor.HAND_CURSOR, name.getCursor().getType());
        assertNull(name.getToolTipText(), "the row's help card replaces a tooltip");
        JComponent row = SettingHelpCard.findRow(name);
        assertNotNull(row);
        assertEquals(CalibrationFieldFactory.SETTING_HELP_ACTION,
            row.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(KeyStroke.getKeyStroke("F1")));
        assertNotNull(row.getActionMap().get(CalibrationFieldFactory.SETTING_HELP_ACTION));
        SettingHelpCard.Help help = (SettingHelpCard.Help) row.getClientProperty(SettingHelpCard.KEY);
        assertEquals("Helped field", help.name);
        assertEquals("First line", help.summary());
        assertTrue(help.hasMore());
    }

    @Test
    public void testRowsWithHelpDropTooltipsThatRepeatTheRow() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getTooltips()).thenReturn(Collections.singletonMap("helped", "Help text"));
        com.opensr5.ini.field.StringIniField helped = new com.opensr5.ini.field.StringIniField("helped", 0, 4);
        com.opensr5.ini.field.StringIniField unhelped = new com.opensr5.ini.field.StringIniField("unhelped", 4, 4);
        when(iniFileModel.findIniField("helped")).thenReturn(java.util.Optional.of(helped));
        when(iniFileModel.findIniField("unhelped")).thenReturn(java.util.Optional.of(unhelped));

        DialogModel dialog = new DialogModel("main", "Main", Arrays.asList(
            new DialogModel.Field("helped", "Helped"),
            new DialogModel.Field("unhelped", "Unhelped")), Collections.emptyList());
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[8]));

        JPanel helpedRow = (JPanel) widget.getContentPane().getComponent(0);
        JPanel unhelpedRow = (JPanel) widget.getContentPane().getComponent(1);
        assertNull(findLabel(helpedRow, "Helped").getToolTipText());
        assertEquals("Double-click to copy", findLabel(unhelpedRow, "Unhelped").getToolTipText());
        assertNull(SettingHelpCard.findRow(unhelpedRow));
    }

    @Test
    public void testDescriptionsShowTheFirstSentenceUnderHelpedSettings() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getTooltips()).thenReturn(Collections.singletonMap(
            "helped", "Turns the fan on above this. Below it the fan stays off."));
        com.opensr5.ini.field.StringIniField helped = new com.opensr5.ini.field.StringIniField("helped", 0, 4);
        com.opensr5.ini.field.StringIniField unhelped = new com.opensr5.ini.field.StringIniField("unhelped", 4, 4);
        when(iniFileModel.findIniField("helped")).thenReturn(java.util.Optional.of(helped));
        when(iniFileModel.findIniField("unhelped")).thenReturn(java.util.Optional.of(unhelped));
        DialogModel dialog = new DialogModel("main", "Main", Arrays.asList(
            new DialogModel.Field("helped", "Helped"),
            new DialogModel.Field("unhelped", "Unhelped")), Collections.emptyList());

        SettingHelpCard.setMode(SettingHelpCard.Mode.DESCRIPTIONS);
        try {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[8]));
            JPanel helpedRow = (JPanel) widget.getContentPane().getComponent(0);
            JPanel unhelpedRow = (JPanel) widget.getContentPane().getComponent(1);

            JTextArea description = (JTextArea) findComponentByName(helpedRow, "settingDescription");
            assertNotNull(description);
            assertEquals("Turns the fan on above this. " + SettingHelpCard.MORE_HINT, description.getText(),
                "the rest of the help is behind the name");
            JComponent line = (JComponent) helpedRow.getComponent(0);
            assertTrue(description.getPreferredSize().width <= line.getPreferredSize().width,
                "a description never makes its row wider");
            assertFalse(description.getText().contains("stays off"), "only the first sentence");
            assertSame(helpedRow, SettingHelpCard.findRow(description), "the description is part of its row");
            assertNull(findComponentByName(unhelpedRow, "settingDescription"));
        } finally {
            SettingHelpCard.setMode(SettingHelpCard.Mode.CARDS);
        }
    }

    @Test
    public void testSettingHelpHtmlEscapesTextAndLinksUrls() {
        String html = CalibrationFieldFactory.formatHelpHtml(
            "Use <unsafe> & value\\nSee https://rusefi.com/docs");

        assertTrue(html.contains("Use &lt;unsafe&gt; &amp; value<br>See "));
        assertTrue(html.contains(
            "<a href='https://rusefi.com/docs'>https://rusefi.com/docs</a>"));
    }

    @Test
    public void testSettingNamesLineUpWithAndWithoutHelp() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        when(iniFileModel.getTooltips()).thenReturn(Collections.singletonMap("helped", "Help text"));

        com.opensr5.ini.field.StringIniField helped =
            new com.opensr5.ini.field.StringIniField("helped", 0, 4);
        com.opensr5.ini.field.StringIniField unhelped =
            new com.opensr5.ini.field.StringIniField("unhelped", 4, 4);
        when(iniFileModel.findIniField("helped")).thenReturn(java.util.Optional.of(helped));
        when(iniFileModel.findIniField("unhelped")).thenReturn(java.util.Optional.of(unhelped));

        DialogModel dialog = new DialogModel("main", "Main", Arrays.asList(
            new DialogModel.Field("helped", "Same width"),
            new DialogModel.Field("unhelped", "Same width")), Collections.emptyList());
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(dialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[8]));

        JPanel helpedRow = (JPanel) widget.getContentPane().getComponent(0);
        JPanel unhelpedRow = (JPanel) widget.getContentPane().getComponent(1);
        // names line up whether or not a setting has help: no icon column, only the underline differs
        assertNull(findComponentByName(helpedRow, "settingHelpSlot"));
        JComponent helpedName = findComponentByName(helpedRow, "settingHelpName");
        assertNotNull(helpedName);
        assertNull(findComponentByName(unhelpedRow, "settingHelpName"));
        JLabel unhelpedName = null;
        for (Component c : unhelpedRow.getComponents()) {
            if (c instanceof JLabel) {
                unhelpedName = (JLabel) c;
                break;
            }
        }
        assertNotNull(unhelpedName);
        assertEquals(java.util.Arrays.asList(helpedRow.getComponents()).indexOf(helpedName),
            java.util.Arrays.asList(unhelpedRow.getComponents()).indexOf(unhelpedName));
        assertEquals(helpedName.getPreferredSize(), unhelpedName.getPreferredSize());
    }

    @Test
    public void testFieldEditorsShareColumn() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        com.opensr5.ini.field.StringIniField shortField =
            new com.opensr5.ini.field.StringIniField("short", 0, 10);
        com.opensr5.ini.field.StringIniField longField =
            new com.opensr5.ini.field.StringIniField("long", 10, 17);
        when(iniFileModel.findIniField("short")).thenReturn(java.util.Optional.of(shortField));
        when(iniFileModel.findIniField("long")).thenReturn(java.util.Optional.of(longField));

        DialogModel nestedDialog = new DialogModel("nested", "Nested",
            Collections.singletonList(new DialogModel.Field("long", "A much longer field label")),
            Collections.emptyList());
        Map<String, DialogModel> dialogs = new HashMap<>();
        dialogs.put("nested", nestedDialog);
        when(iniFileModel.getDialogs()).thenReturn(dialogs);

        DialogModel mainDialog = new DialogModel("main", "Main",
            Collections.singletonList(new DialogModel.Field("short", "Mode")),
            Collections.emptyList(),
            Collections.singletonList(new PanelModel("nested", "north", null, null)), null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, ConfigurationImageTestHelper.newLittleEndian(new byte[27]));

        JPanel content = widget.getContentPane();
        JPanel firstRow = (JPanel) content.getComponent(0);
        JPanel nestedPanel = (JPanel) content.getComponent(1);
        JPanel secondRow = (JPanel) CalibrationDialogWidget.panelBody(nestedPanel).getComponent(0);
        layoutTree(content);

        JTextField firstEditor = getTextFieldFromRow(firstRow);
        JTextField secondEditor = getTextFieldFromRow(secondRow);
        assertNotNull(firstEditor);
        assertNotNull(secondEditor);
        assertEquals(10, firstEditor.getColumns());
        assertEquals(17, secondEditor.getColumns());
        assertEquals(
            SwingUtilities.convertPoint(firstRow, firstEditor.getLocation(), content).x,
            SwingUtilities.convertPoint(secondRow, secondEditor.getLocation(), content).x);
    }

    private static void layoutTree(Container container) {
        container.setSize(container.getPreferredSize());
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                layoutTree((Container) component);
            }
        }
    }

    private static JTextField getTextFieldFromRow(JPanel row) {
        for (Component component : row.getComponents()) {
            if (component instanceof JTextField) {
                return (JTextField) component;
            }
        }
        return null;
    }

    private static JComboBox<?> getComboBoxFromRow(JPanel row) {
        for (Component component : row.getComponents()) {
            if (component instanceof JComboBox) {
                return (JComboBox<?>) component;
            }
        }
        return null;
    }

    private static JButton getButtonFromRow(JPanel row) {
        for (Component component : row.getComponents()) {
            if (component instanceof JButton) {
                return (JButton) component;
            }
        }
        return null;
    }

    private static JButton findButtonByName(Container container, String name) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton && name.equals(component.getName())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton nested = findButtonByName((Container) component, name);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static JComponent findComponentByName(Container container, String name) {
        for (Component component : container.getComponents()) {
            if (component instanceof JComponent && name.equals(component.getName())) {
                return (JComponent) component;
            }
            if (component instanceof Container) {
                JComponent nested = findComponentByName((Container) component, name);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Test
    public void testTextOnlyFieldBackgroundColor() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        List<DialogModel.Field> fields = new ArrayList<>();
        fields.add(new DialogModel.Field("key1", "!Red Label"));
        fields.add(new DialogModel.Field("key2", "#Blue Label"));
        fields.add(new DialogModel.Field("key3", "Normal Label"));

        DialogModel mainDialog = new DialogModel("main", "Main", fields, Collections.emptyList());

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        assertEquals(3, content.getComponentCount());

        // '!' and '#' lines are warning and info callouts; the marker is not displayed
        JLabel redLabel = getLabelFromRow((JPanel) content.getComponent(0));
        assertEquals("Red Label", redLabel.getText());
        assertTrue(((CalibrationFieldFactory.CalloutIcon) redLabel.getIcon()).isWarning());

        JLabel blueLabel = getLabelFromRow((JPanel) content.getComponent(1));
        assertEquals("Blue Label", blueLabel.getText());
        assertFalse(((CalibrationFieldFactory.CalloutIcon) blueLabel.getIcon()).isWarning());

        JLabel normalLabel = getLabelFromRow((JPanel) content.getComponent(2));
        assertEquals("Normal Label", normalLabel.getText());
        assertNotEquals(Color.RED, normalLabel.getBackground());
        assertNotEquals(Color.BLUE, normalLabel.getBackground());
        // an uncoloured label lets the dialog card show through: no grey box behind the text
        assertFalse(normalLabel.isOpaque());
    }

    private JLabel getLabelFromRow(JPanel row) {
        for (Component c : row.getComponents()) {
            if (c instanceof JLabel) return (JLabel) c;
            if (c instanceof JPanel && CalibrationFieldFactory.CALLOUT_NAME.equals(c.getName())) {
                return getLabelFromRow((JPanel) c);
            }
        }
        return null;
    }

    @Test
    public void entitlementPcStringHasAnEditorAndApplySendsItsValue() throws Throwable {
        String text = "[PcVariables]\n"
            + "entitlementCode = string, ASCII, 40, 40, noMsqSave\n"
            + "[ControllerCommands]\n"
            + "cmd_apply_entitlement = \"Eapplyentitlement\\x20\\$entitlementCode\"\n"
            + "[UserDefined]\n"
            + "dialog = entitlements, \"Entitlements\"\n"
            + "field = \"Unlock code\", entitlementCode\n"
            + "commandButton = \"Apply Code\", cmd_apply_entitlement\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))),
            "entitlements.ini", mock(IniFileMetaInfo.class));
        assertEquals(40, ini.getPcStringVariables().get("entitlementCode"));
        assertTrue(ini.getPcVariableNames().contains("entitlementCode"));
        assertTrue(ini.findIniField("entitlementCode").isEmpty());
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        LinkManager link = mock(LinkManager.class);
        doAnswer(call -> {
            call.getArgument(0, Runnable.class).run();
            return null;
        }).when(link).submit(any(Runnable.class));

        SwingUtilities.invokeAndWait(() -> {
            UIContext context = spy(new UIContext());
            doReturn(protocol).when(context).getBinaryProtocol();
            doReturn(link).when(context).getLinkManager();
            context.iniFileState.setIniFileModelForTest(ini);
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            try {
                ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[]{42});
                widget.update("entitlements", ini, image);
                JPanel content = widget.getContentPane();
                JLabel label = findLabel(content, "Unlock code");
                assertNotNull(label);
                assertInstanceOf(JTextField.class, label.getLabelFor());
                JTextField editor = (JTextField) label.getLabelFor();

                JButton apply = UiUtils.getAllComponents(content).stream()
                    .filter(JButton.class::isInstance).map(JButton.class::cast)
                    .filter(button -> "Apply Code".equals(button.getText()))
                    .findFirst().orElseThrow();
                apply.doClick();
                verifyNoInteractions(protocol);

                String code = "bench\\x41";
                editor.setText(code);
                apply.doClick();
                verify(protocol).executeCommand('E',
                    ("applyentitlement " + code).getBytes(StandardCharsets.US_ASCII),
                    "cmd_apply_entitlement");
                assertArrayEquals(image.getContent(), widget.getWorkingImage().getContent());
            } finally {
                widget.destroy();
            }
        });
    }

    @Test
    public void testDecodeIniCommandBytesTypicalPayload() {
        // "Z\x00\x13\x00\x01" → [0x5A, 0x00, 0x13, 0x00, 0x01]
        byte[] result = CalibrationDialogWidget.decodeIniCommandBytes("Z\\x00\\x13\\x00\\x01");
        assertArrayEquals(new byte[]{0x5A, 0x00, 0x13, 0x00, 0x01}, result);
    }

    @Test
    public void testDecodeIniCommandBytesAllEscapes() {
        // Payload with all-escape content
        byte[] result = CalibrationDialogWidget.decodeIniCommandBytes("\\x00\\xFF\\x1e\\x22");
        assertArrayEquals(new byte[]{0x00, (byte) 0xFF, 0x1e, 0x22}, result);
    }

    @Test
    public void testDecodeIniCommandBytesOnlyLiteral() {
        // No escape sequences, just ASCII
        byte[] result = CalibrationDialogWidget.decodeIniCommandBytes("ZAB");
        assertArrayEquals(new byte[]{'Z', 'A', 'B'}, result);
    }

    @Test
    public void testDecodeIniCommandBytesEmpty() {
        byte[] result = CalibrationDialogWidget.decodeIniCommandBytes("");
        assertArrayEquals(new byte[0], result);
    }

    @Test
    public void testLinkLabel() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());

        List<DialogModel.Field> fields = new ArrayList<>();
        fields.add(new DialogModel.Field("key1", "!<html><a href=https://rusefi.com/s/vvt>https://rusefi.com/s/vvt</a></html>"));

        DialogModel mainDialog = new DialogModel("main", "Main", fields, Collections.emptyList());

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel content = widget.getContentPane();
        assertEquals(1, content.getComponentCount());

        // outside a titled group a bare link is named "Guide", its URL in the tooltip
        JLabel linkLabel = getLabelFromRow((JPanel) content.getComponent(0));
        assertEquals("Guide ↗", linkLabel.getText());
        assertEquals("https://rusefi.com/s/vvt", linkLabel.getToolTipText());
        assertEquals(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR), linkLabel.getCursor());
        assertTrue(linkLabel.getMouseListeners().length >= 1, "opens the link on click");
        assertNull(linkLabel.getIcon(), "a '!' line that is only a link is not a warning");
        assertNotEquals(Color.RED, linkLabel.getBackground());
    }

    /** A titled group's link-only text line becomes "<Group> guide ↗" in its title line. */
    @Test
    public void linkLineMovesIntoTheGroupHeader() {
        IniFileModel iniFileModel = mock(IniFileModel.class);
        when(iniFileModel.getCurves()).thenReturn(Collections.emptyMap());
        Map<String, DialogModel> dialogs = new HashMap<>();
        when(iniFileModel.getDialogs()).thenReturn(dialogs);
        dialogs.put("fuelGroup", new DialogModel("fuelGroup", "Fuel", Arrays.asList(
            new DialogModel.Field("link", "!https://rusefi.com/s/fuel"),
            new DialogModel.Field("note", "Fuel strategy goes here")), Collections.emptyList()));
        DialogModel mainDialog = new DialogModel("main", "Main", Collections.emptyList(), Collections.emptyList(),
            Collections.singletonList(new PanelModel("fuelGroup", null, null, null)), null);

        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(mainDialog, iniFileModel, null);

        JPanel group = (JPanel) UiUtils.getAllComponents(widget.getContentPane()).stream()
            .filter(c -> "Fuel".equals(c.getName())).findFirst().orElse(null);
        assertNotNull(group);
        // [tag:panel_header] the link is a label on the group's title line
        JLabel link = null;
        for (Component c : UiUtils.getAllComponents(group)) {
            if (c instanceof JLabel) {
                assertFalse(((JLabel) c).getText().contains("rusefi.com"), "no row for the link line");
                if ("Fuel guide ↗".equals(((JLabel) c).getText())) {
                    link = (JLabel) c;
                }
            }
        }
        assertNotNull(link);
        JPanel body = CalibrationDialogWidget.panelBody(group);
        assertFalse(SwingUtilities.isDescendingFrom(link, body), "in the header, not among the settings");
        assertEquals(CalibrationDialogWidget.HEADER_LINK, link.getParent().getName(),
            "at the right of the title line");
    }
}
