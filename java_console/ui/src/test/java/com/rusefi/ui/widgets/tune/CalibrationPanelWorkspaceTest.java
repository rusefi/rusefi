package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.formdev.flatlaf.FlatLightLaf;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.util.UiUtils;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.beans.XMLDecoder;
import java.beans.XMLEncoder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.*;

class CalibrationPanelWorkspaceTest {
    @Test
    void softwareKnockSplitsOneLayoutLevelAtATime() throws Throwable {
        IniFileModel ini = exampleIni();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture fixture = new Fixture(ini, config)) {
                fixture.primary.update("softwareKnock", ini, ConfigurationImageTestHelper.newLittleEndian(ini.getMetaInfo().getPageSize(0)));
                fixture.workspace.detachCurrentPanel();
                FakeWindow original = fixture.windows.get(0);
                assertTrue(original.canSplit);
                original.move(new Rectangle(120, 100, 900, 700));
                original.split.run();
                assertTrue(original.disposed);
                assertEquals(3, fixture.windows.size());
                assertEquals("softwareKnockLeft", config.getChild("panel0").getProperty("key"));
                assertEquals("knockThresholdCurve", config.getChild("panel1").getProperty("key"));
                FakeWindow left = fixture.windows.get(1);
                assertEquals("Software Knock — Left", left.title);
                assertEquals(120, left.bounds.x);
                assertTrue(left.bounds.y <= 100, "Keep a tall child panel within the available screen");
                assertTrue(new Rectangle(0, 0, 1280, 960).contains(left.bounds));
                assertTrue(left.canSplit);
                assertFalse(fixture.windows.get(2).canSplit);
                left.split.run();
                assertTrue(left.disposed);
                assertEquals(3, config.getIntProperty("count", 0));
                FakeWindow sense = fixture.windows.get(3);
                FakeWindow response = fixture.windows.get(4);
                assertEquals("Sense", sense.title);
                assertEquals("Response", response.title);
                assertTrue(sense.canSplit, "Sense has its own controls and a nested cylinder-mapping panel");
                assertFalse(response.canSplit);
                find(sense.content, JCheckBox.class).doClick();
                SettingFieldInput.type(find(sense.content, JTextField.class), "92");
                assertEquals("92.0", ConfigurationImageGetterSetter.getStringValue(
                    ini.findIniField("cylinderBore").get(), fixture.primary.getWorkingImage()));
            }
            try (Fixture restored = new Fixture(ini, roundTrip(config))) {
                restored.primary.update("softwareKnock", ini, ConfigurationImageTestHelper.newLittleEndian(ini.getMetaInfo().getPageSize(0)));
                restored.workspace.restoreWindows();
                assertEquals(3, restored.windows.size());
                assertTrue(restored.windows.stream().noneMatch(window -> "Software Knock".equals(window.title)));
            }
        });
    }

    /**
     * [tag:page_title_bar] The page's header line names it on the left: by its title, or by its
     * menu entry when the dialog has none. A detached window names it in its own title bar.
     */
    @Test
    void pageHeaderLineShowsThePageName() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                assertEquals("First", pageTitle(fixture.primary.getContentPane()));
                fixture.select("untitled");
                assertEquals("Trigger", pageTitle(fixture.primary.getContentPane()), "named by its menu entry");
                fixture.select("table");
                assertEquals("Table", pageTitle(fixture.primary.getContentPane()));
                assertFalse(labelShown(fixture.primary.getContentPane(), "Table", CalibrationDialogWidget.PAGE_TITLE),
                    "the table's toolbar does not repeat the name");

                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                assertNull(pageTitle(fixture.windows.get(0).content), "the window's title bar names it");
            }
        });
    }

    private static String pageTitle(Component component) {
        if (CalibrationDialogWidget.PAGE_TITLE.equals(component.getName()) && component.isVisible()) {
            return ((JLabel) component).getText();
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                String title = pageTitle(child);
                if (title != null) {
                    return title;
                }
            }
        }
        return null;
    }

    /** A visible label with this text, other than the one named {@code except}. */
    private static boolean labelShown(Component component, String text, String except) {
        if (!component.isVisible()) {
            return false;
        }
        if (component instanceof JLabel && text.equals(((JLabel) component).getText()) && !except.equals(component.getName())) {
            return true;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (labelShown(child, text, except)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** [tag:unburned_marks] #10671: a detached panel marks an edit made elsewhere and clears after a burn. */
    @Test
    void detachedPanelsShowAndClearUnburnedMarks() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                ConfigurationImage[] burned = {fixture.primary.getWorkingImage().clone()};
                fixture.workspace.setBurnedImage(() -> burned[0]);
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                FakeWindow first = fixture.windows.get(0);
                assertFalse(hasVisibleUnburnedMark(first.content));

                fixture.select("second");
                SettingFieldInput.type(find(fixture.primary.getContentPane(), JTextField.class), "44");
                assertEquals("44", find(first.content, JTextField.class).getText());
                assertTrue(hasVisibleUnburnedMark(first.content), "the detached copy of the setting is marked");
                assertTrue(hasVisibleUnburnedMark(fixture.primary.getContentPane()));

                burned[0] = fixture.primary.getWorkingImage().clone(); // as after a burn
                fixture.workspace.refreshUnburnedMarks();
                assertFalse(hasVisibleUnburnedMark(first.content));
                assertFalse(hasVisibleUnburnedMark(fixture.primary.getContentPane()));
            }
        });
    }

    private static boolean hasVisibleUnburnedMark(Container parent) {
        for (Component child : parent.getComponents()) {
            if ("unburnedRevert".equals(child.getName()) && child.isVisible()) {
                return true;
            }
            if (child instanceof Container && hasVisibleUnburnedMark((Container) child)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void untitledLayoutDialogTakesItsMenuLabel() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("untitled");
                fixture.workspace.detachCurrentPanel();
                FakeWindow window = fixture.windows.get(0);
                assertEquals("Trigger", window.title, "named by the menu entry, not \"Settings\"");
                window.split.run();
                assertEquals("Trigger — Left", fixture.windows.get(1).title);
                assertEquals("Second", fixture.windows.get(2).title);
            }
        });
    }

    /** [tag:tune_undo_keys] Every page window, detached, split or restored, gets the tune's undo keys. */
    @Test
    void pageWindowsGetTheUndoKeys() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            List<JComponent> hosts = new ArrayList<>();
            try (Fixture fixture = new Fixture(ini, config)) {
                fixture.workspace.setUndoKeys(hosts::add);
                fixture.select("combined");
                fixture.workspace.detachCurrentPanel();
                assertEquals(List.of(fixture.windows.get(0).content), hosts);
                fixture.windows.get(0).split.run();
                for (FakeWindow window : fixture.windows.subList(1, fixture.windows.size())) {
                    assertTrue(hosts.contains(window.content), window.title + " has the keys");
                }
            }
            hosts.clear();
            try (Fixture restored = new Fixture(ini, roundTrip(config))) {
                restored.workspace.setUndoKeys(hosts::add);
                restored.workspace.restoreWindows();
                assertFalse(restored.windows.isEmpty());
                for (FakeWindow window : restored.windows) {
                    assertTrue(hosts.contains(window.content), "restored " + window.title + " has the keys");
                }
            }
        });
    }

    @Test
    void splitPreservesParentControlsReusesOpenChildrenAndRestoresGeneralWindow() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture fixture = new Fixture(ini, config)) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                FakeWindow first = fixture.windows.get(0);
                fixture.select("combined");
                fixture.workspace.detachCurrentPanel();
                FakeWindow combined = fixture.windows.get(1);
                combined.split.run();
                assertTrue(combined.disposed);
                assertFalse(first.disposed);
                assertEquals(4, fixture.windows.size(), "Reuse the already-open first panel");
                assertEquals(3, config.getIntProperty("count", 0));
                FakeWindow general = fixture.windows.get(2);
                assertEquals("Combined — General", general.title);
                assertFalse(general.canSplit);
                assertNull(find(general.content, JTable.class), "General excludes the child curve");
                SettingFieldInput.type(find(general.content, JTextField.class), "44");
                assertEquals("44", find(first.content, JTextField.class).getText());
                assertEquals("44", find(fixture.primary.getContentPane(), JTextField.class).getText());
                assertTrue(config.getChild("panel1").getBoolProperty("ownContent"));
            }
            try (Fixture restored = new Fixture(ini, roundTrip(config))) {
                restored.workspace.restoreWindows();
                assertEquals(3, restored.windows.size());
                FakeWindow general = restored.windows.get(1);
                assertEquals("Combined — General", general.title);
                assertFalse(general.canSplit);
                assertNull(find(general.content, JTable.class));
            }
        });
    }

    @Test
    void splitCommitsAnActiveTableEditorBeforeReplacingItsWindow() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("charts");
                fixture.workspace.detachCurrentPanel();
                FakeWindow original = fixture.windows.get(0);
                JTable table = find(original.content, JTable.class);
                table.changeSelection(0, 1, false, false);
                assertTrue(table.editCellAt(0, 1));
                ((JTextField) table.getEditorComponent()).setText("72");
                original.split.run();
                assertTrue(original.disposed);
                assertEquals("72", find(fixture.windows.get(1).content, JTable.class).getValueAt(0, 1).toString());
                assertEquals("72", find(fixture.primary.getContentPane(), JTable.class).getValueAt(0, 1).toString());
            }
        });
    }

    @Test
    void leavesAndUnresolvableLayoutsCannotSplit() throws Throwable {
        IniFileModel ini = ini();
        assertTrue(new CalibrationPanelKey("first").splitParts(ini).isEmpty());
        assertTrue(new CalibrationPanelKey("curve").splitParts(ini).isEmpty());
        assertTrue(new CalibrationPanelKey("combined", true).splitParts(ini).isEmpty());
        assertTrue(new CalibrationPanelKey("incomplete").splitParts(ini).isEmpty());
        assertTrue(new CalibrationPanelKey("recursive").splitParts(ini).isEmpty());
        assertEquals(2, new CalibrationPanelKey("charts").splitParts(ini).size());
    }

    @Test
    void multisparkDetachesAtItsFormCornerAndPreferredSize() throws Throwable {
        IniFileModel ini = exampleIni();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.primary.update("multisparkSettings", ini,
                    ConfigurationImageTestHelper.newLittleEndian(ini.getMetaInfo().getPageSize(0)));
                JComponent layer = fixture.workspace.getContent();
                layer.setSize(1500, 900);
                layout(layer);
                // The form's deferred wrapping/layout pass is also used when shown on a desktop.
                layout(layer);
                JComponent form = fixture.primary.getPanelFrame();
                Rectangle bounds = SwingUtilities.convertRectangle(form, new Rectangle(form.getSize()), layer);
                assertTrue(bounds.width < 1500);
                assertTrue(bounds.height < 900);
                // [tag:page_detach_button] always shown, at the right end of the page's header line
                JButton detach = fixture.primary.getDetachButtonForTests();
                assertTrue(detach.isShowing() || detach.isVisible());
                Rectangle button = SwingUtilities.convertRectangle(detach.getParent(), detach.getBounds(), layer);
                assertTrue(bounds.contains(button), "inside the page's card");
                assertTrue(bounds.x + bounds.width - (button.x + button.width) < 36, "at its right end");
                assertTrue(button.y - bounds.y < 24, "in its first line");
                detach.doClick();
                FakeWindow window = fixture.windows.get(0);
                assertEquals("Multispark", window.title);
                assertEquals(window.content.getPreferredSize(), window.bounds.getSize());
                assertTrue(window.bounds.width < 1500);
                assertTrue(window.bounds.height < 900);
            }
        });
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layout((Container) child);
            }
        }
    }

    @Test
    void freshDetachedWindowFitsCompactContent() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.getContent().setSize(1000, 800);
                fixture.workspace.getContent().doLayout();
                fixture.workspace.detachCurrentPanel();
                FakeWindow window = fixture.windows.get(0);
                assertEquals(window.content.getPreferredSize(), window.bounds.getSize());
                assertTrue(window.bounds.width < 1000);
                assertTrue(window.packToContent, "Repack fresh windows after native decorations are known");
                assertTrue(window.bounds.height < 400, "A compact form must not inherit the tile height");
            }
        });
    }

    @Test
    void newWindowOpensOnOwnersScreen() throws Throwable {
        IniFileModel ini = ini();
        List<Rectangle> screens = Arrays.asList(
            new Rectangle(0, 0, 1920, 1040), new Rectangle(-1280, 0, 1280, 984));
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node(), screens)) {
                Window owner = mock(Window.class);
                when(owner.getBounds()).thenReturn(new Rectangle(-1100, 100, 900, 700));
                fixture.workspace.restore(owner);
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                assertEquals(new Point(-1240, 40), fixture.windows.get(0).bounds.getLocation(),
                    "A fresh detached window should open on the owner's display");
            }
        });
    }

    @Test
    void nativeWindowsHoverEditAndRestore() throws Throwable {
        checkNativeWindows(false);
    }

    @Test
    void nativeWindowsWithConsoleTheme() throws Throwable {
        checkNativeWindows(true);
    }

    @Test
    void nativeTitleBarSplitsIntoCompactWindowsAndStillCloses() throws Throwable {
        assumeFalse(GraphicsEnvironment.isHeadless());
        IniFileModel ini = ini();
        Node config = new Node();
        JFrame[] owner = new JFrame[1];
        CalibrationPanelWorkspace[] workspace = new CalibrationPanelWorkspace[1];
        JDialog[] original = new JDialog[1];
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            SwingUtilities.invokeAndWait(() -> {
                FlatLightLaf.setup();
                owner[0] = new JFrame("Split workspace test");
                workspace[0] = new CalibrationPanelWorkspace(new UIContext(), config);
                workspace[0].getPrimary().update("combined", ini, initialImage());
                owner[0].add(workspace[0].getContent());
                owner[0].setBounds(30, 30, 700, 450);
                owner[0].setVisible(true);
                workspace[0].detachCurrentPanel();
                original[0] = (JDialog) Arrays.stream(owner[0].getOwnedWindows())
                    .filter(Window::isShowing).findFirst().get();
                original[0].setBounds(100, 70, 1100, 850);
            });
            Robot robot = new Robot();
            robot.setAutoDelay(60);
            robot.setAutoWaitForIdle(true);
            bringToFront(robot, original[0]);
            Point[] point = new Point[1];
            SwingUtilities.invokeAndWait(() -> {
                JButton split = namedButton(original[0], "Split panel");
                JButton close = namedButton(original[0], "Close");
                assertNotNull(split);
                assertNotNull(close);
                assertTrue(split.isShowing());
                assertSame(close.getParent(), split.getParent());
                assertEquals(close.getX(), split.getX() + split.getWidth(), "Split sits immediately beside Close");
                assertNotNull(split.getIcon());
                assertTrue(split.getText() == null || split.getText().isEmpty());
                point[0] = split.getLocationOnScreen();
                point[0].translate(split.getWidth() / 2, split.getHeight() / 2);
            });
            robot.mouseMove(point[0].x, point[0].y);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            awaitOnEdt("Split replaces the window with three compact ones", () -> !original[0].isDisplayable()
                && Arrays.stream(owner[0].getOwnedWindows()).filter(Window::isShowing).count() == 3);
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(original[0].isDisplayable());
                Window[] children = Arrays.stream(owner[0].getOwnedWindows()).filter(Window::isShowing)
                    .toArray(Window[]::new);
                assertEquals(3, children.length);
                assertEquals(3, config.getIntProperty("count", 0));
                for (Window child : children) {
                    assertTrue(child.getWidth() < 1100);
                    assertTrue(child.getHeight() < 850);
                    assertFalse(namedButton(child, "Split panel").isShowing(), "These child panels are leaves");
                }
                JDialog general = (JDialog) Arrays.stream(children)
                    .filter(child -> "Combined — General".equals(((JDialog) child).getTitle())).findFirst().get();
                SettingFieldInput.type(find(general, JTextField.class), "48");
                assertEquals("48", find(workspace[0].getPrimary().getContentPane(), JTextField.class).getText());
                general.toFront();
                JButton close = namedButton(general, "Close");
                point[0] = close.getLocationOnScreen();
                point[0].translate(close.getWidth() / 2, close.getHeight() / 2);
            });
            robot.waitForIdle();
            robot.mouseMove(point[0].x, point[0].y);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            awaitOnEdt("Close removes the window from the layout", () -> config.getIntProperty("count", 0) == 2);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (workspace[0] != null) {
                    workspace[0].destroy();
                }
                if (owner[0] != null) {
                    owner[0].dispose();
                }
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    /**
     * Robot input goes to whatever is on screen at that point, and Windows may open a test window
     * behind the IDE: keep the window on top for the test (its windows are disposed afterwards).
     */
    private static void bringToFront(Robot robot, Window window) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            window.setAlwaysOnTop(true);
            window.toFront();
        });
        robot.waitForIdle();
        awaitOnEdt("The test window is on screen", window::isShowing);
    }

    /**
     * Robot returns before the OS has delivered its native input to Java, so a check made straight
     * away can run first on a busy machine: check on the EDT until it holds, for up to 3 s.
     */
    private static void awaitOnEdt(String message, BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        boolean[] holds = new boolean[1];
        while (true) {
            SwingUtilities.invokeAndWait(() -> holds[0] = condition.getAsBoolean());
            if (holds[0]) {
                return;
            }
            if (System.nanoTime() > deadline) {
                fail(message);
            }
            Thread.sleep(20);
        }
    }

    private static JButton namedButton(Component component, String name) {
        if (component instanceof JButton
                && name.equals(component.getAccessibleContext().getAccessibleName())) {
            return (JButton) component;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                JButton found = namedButton(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void checkNativeWindows(boolean flatLaf) throws Throwable {
        assumeFalse(GraphicsEnvironment.isHeadless());
        IniFileModel ini = ini();
        Node config = new Node();
        JFrame[] owner = new JFrame[1];
        CalibrationPanelWorkspace[] workspace = new CalibrationPanelWorkspace[1];
        LookAndFeel previous = UIManager.getLookAndFeel();
        Rectangle savedBounds = new Rectangle(330, 160, 640, 400);
        int[] packedHeight = new int[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                if (flatLaf) {
                    FlatLightLaf.setup();
                }
                owner[0] = new JFrame("Calibration workspace test");
                workspace[0] = new CalibrationPanelWorkspace(new UIContext(), config);
                workspace[0].getPrimary().update("first", ini, initialImage());
                owner[0].add(workspace[0].getContent());
                owner[0].setBounds(30, 30, 700, 450);
                owner[0].setVisible(true);
            });
            Robot robot = new Robot();
            robot.setAutoDelay(60);
            robot.setAutoWaitForIdle(true);
            bringToFront(robot, owner[0]);
            Point[] point = new Point[1];
            SwingUtilities.invokeAndWait(() -> {
                JTextField field = find(workspace[0].getPrimary().getContentPane(), JTextField.class);
                point[0] = field.getLocationOnScreen();
            });
            awaitOnEdt("The page's detach button shows in its header line", () ->
                workspace[0].getPrimary().getDetachButtonForTests().isShowing());
            SwingUtilities.invokeAndWait(() -> {
                point[0] = workspace[0].getPrimary().getDetachButtonForTests().getLocationOnScreen();
            });
            robot.mouseMove(point[0].x + 14, point[0].y + 14);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            awaitOnEdt("The click detaches the panel into its own window", () ->
                Arrays.stream(owner[0].getOwnedWindows()).anyMatch(Window::isShowing));
            SwingUtilities.invokeAndWait(() -> {
                Window detached = Arrays.stream(owner[0].getOwnedWindows()).filter(Window::isShowing).findFirst().get();
                assertTrue(detached.getWidth() < owner[0].getWidth());
                assertTrue(detached.getHeight() < owner[0].getHeight() / 2);
                JScrollPane scroll = find(detached, JScrollPane.class);
                assertEquals(scroll.getPreferredSize(), ((JDialog) detached).getContentPane().getSize(),
                    "Pack around the form, with native window decorations outside the preferred content size");
                SettingFieldInput.type(find(detached, JTextField.class), "58");
                assertEquals("58", find(workspace[0].getPrimary().getContentPane(), JTextField.class).getText());
                packedHeight[0] = detached.getHeight();
                detached.setBounds(savedBounds);
            });
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> {
                workspace[0].destroy();
                owner[0].dispose();
                assertEquals(1, config.getIntProperty("count", 0));

                // Restore before the owner opens, with the primary page unselected and its tab hidden.
                owner[0] = new JFrame("Other tab");
                owner[0].add(new JLabel("Another tab is selected"));
                owner[0].setBounds(30, 30, 700, 450);
                workspace[0] = new CalibrationPanelWorkspace(new UIContext(), roundTrip(config));
                workspace[0].getPrimary().update((String) null, ini, initialImage());
                workspace[0].restore(owner[0]);
                owner[0].setVisible(true);
            });
            robot.waitForIdle();
            awaitOnEdt("The detached window is restored", () ->
                Arrays.stream(owner[0].getOwnedWindows()).anyMatch(Window::isShowing));
            SwingUtilities.invokeAndWait(() -> {
                Window detached = Arrays.stream(owner[0].getOwnedWindows()).filter(Window::isShowing).findFirst().get();
                // [tag:table_window_fit] The saved size was taller than the form: the restored window
                // keeps its place and width and shrinks to the height it was packed at.
                assertEquals(new Rectangle(savedBounds.x, savedBounds.y, savedBounds.width, packedHeight[0]),
                    detached.getBounds());
                detached.dispatchEvent(new WindowEvent(detached, WindowEvent.WINDOW_CLOSING));
                assertFalse(detached.isDisplayable());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (workspace[0] != null) {
                    workspace[0].destroy();
                }
                if (owner[0] != null) {
                    owner[0].dispose();
                }
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    // [tag:detached_calibration_sync] Exercise real editors in multiple views, including overlapping
    // fields and replacements from the toolbar; comparing images alone misses stale rendered controls.
    @Test
    void editsPropagateInBothDirectionsWithoutRebuildingTheSource() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                FakeWindow first = fixture.windows.get(0);
                fixture.select("second");
                fixture.workspace.detachCurrentPanel();
                FakeWindow second = fixture.windows.get(1);
                AtomicInteger edits = new AtomicInteger();
                fixture.workspace.setOnConfigChange(image -> edits.incrementAndGet());

                JTextField source = find(first.content, JTextField.class);
                SettingFieldInput.type(source, "37");
                assertSame(source, find(first.content, JTextField.class));
                assertEquals("37", find(second.content, JTextField.class).getText());
                assertEquals("37", find(fixture.primary.getContentPane(), JTextField.class).getText());
                assertEquals(1, edits.get(), "Peer refreshes must not emit edits");

                find(fixture.primary.getContentPane(), JCheckBox.class).doClick();
                assertTrue(find(first.content, JCheckBox.class).isSelected());
                assertTrue(find(second.content, JCheckBox.class).isSelected());
                find(second.content, JComboBox.class).setSelectedItem("Gamma");
                assertEquals("Gamma", find(first.content, JComboBox.class).getSelectedItem());
                assertEquals("Gamma", find(fixture.primary.getContentPane(), JComboBox.class).getSelectedItem());

                fixture.select("other");
                SettingFieldInput.type(find(fixture.primary.getContentPane(), JTextField.class), "62");
                SettingFieldInput.type(find(first.content, JTextField.class), "41");
                assertEquals("62", find(fixture.primary.getContentPane(), JTextField.class).getText());
                assertEquals(62, fixture.primary.getWorkingImage().getContent()[3]);
                fixture.select("first");
                assertEquals("41", find(fixture.primary.getContentPane(), JTextField.class).getText());
                assertTrue(find(fixture.primary.getContentPane(), JCheckBox.class).isSelected());
            }
        });
    }

    @Test
    void primaryNavigationDoesNotRebuildDetachedViewsWhenImageContentsAreUnchanged() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                JTextField beforeNavigation = find(fixture.windows.get(0).content, JTextField.class);

                fixture.select("second");

                assertSame(beforeNavigation, find(fixture.windows.get(0).content, JTextField.class),
                    "Primary navigation should preserve detached controls when image data is unchanged");
            }
        });
    }

    @Test
    void primaryNavigationRefreshesDetachedViewsWhenInPlaceImageContentsChanged() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                ConfigurationImage working = fixture.primary.getWorkingImage();
                working.getContent()[0] = 82;

                fixture.select("second");

                assertEquals("82", find(fixture.windows.get(0).content, JTextField.class).getText(),
                    "Detached controls must refresh when mutable working-image contents change");
            }
        });
    }

    @Test
    void primaryViewRefreshesDetachedViewsWhenIniModelChangesWithSameImage() throws Throwable {
        IniFileModel ini = ini();
        IniFileModel replacement = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                JTextField beforeReplacement = find(fixture.windows.get(0).content, JTextField.class);

                fixture.primary.update("second", replacement, fixture.primary.getWorkingImage());

                assertNotSame(beforeReplacement, find(fixture.windows.get(0).content, JTextField.class),
                    "Detached controls must refresh when their INI model instance changes");
            }
        });
    }

    @Test
    void navigationAfterDetachedEditPreservesDetachedEditor() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                JTextField edited = find(fixture.windows.get(0).content, JTextField.class);
                SettingFieldInput.type(edited, "38");

                fixture.select("second");

                assertSame(edited, find(fixture.windows.get(0).content, JTextField.class));
                assertEquals("38", edited.getText());
            }
        });
    }

    @Test
    void tableAndCurveEditsReachEveryViewAndPreserveOtherFields() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("table");
                fixture.workspace.detachCurrentPanel();
                FakeWindow tableWindow = fixture.windows.get(0);
                fixture.select("curve");
                fixture.workspace.detachCurrentPanel();
                FakeWindow curveWindow = fixture.windows.get(1);
                fixture.select("table");
                JTable detached = find(tableWindow.content, JTable.class);
                edit(detached, 0, 1, "72");
                assertSame(detached, find(tableWindow.content, JTable.class));
                assertEquals("72", find(fixture.primary.getContentPane(), JTable.class).getValueAt(0, 1).toString());
                edit(find(curveWindow.content, JTable.class), 0, 1, "9");
                fixture.select("curve");
                assertEquals("9", find(fixture.primary.getContentPane(), JTable.class).getValueAt(0, 1).toString());
                fixture.select("table");
                assertEquals("72", find(fixture.primary.getContentPane(), JTable.class).getValueAt(0, 1).toString());
            }
        });
    }

    @Test
    void undoRedoDiscardAndImageReplacementSynchronizeDetachedPanels() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture fixture = new Fixture(ini, new Node())) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                FakeWindow detached = fixture.windows.get(0);
                AtomicReference<ConfigurationImage> session = new AtomicReference<>(fixture.primary.getWorkingImage().clone());
                AtomicReference<String> key = new AtomicReference<>("first");
                TuningToolbarWidget toolbar = new TuningToolbarWidget(fixture.context, fixture.primary, key,
                    session, session.get().clone(), UpdateOperationCallbacks.DUMMY, () -> { }, failed -> { });
                fixture.workspace.setOnConfigChange(image -> {
                    toolbar.onEdit(session.get());
                    session.set(image.clone());
                });
                try {
                    SettingFieldInput.type(find(detached.content, JTextField.class), "45");
                    toolbar.flushBeforeNavigate();
                    button(toolbar.getPanel(), "Undo").doClick();
                    assertEquals("10", find(detached.content, JTextField.class).getText());
                    button(toolbar.getPanel(), "Redo").doClick();
                    assertEquals("45", find(detached.content, JTextField.class).getText());
                    button(toolbar.getPanel(), "Discard changes").doClick();
                    assertEquals("10", find(detached.content, JTextField.class).getText());

                    ConfigurationImage loaded = initialImage();
                    loaded.getContent()[0] = 81;
                    fixture.primary.update("first", ini, loaded);
                    assertEquals("81", find(detached.content, JTextField.class).getText());
                    // Restored detached windows also work before a primary menu page is selected.
                    key.set(null);
                    fixture.primary.update((String) null, ini, session.get());
                    SettingFieldInput.type(find(detached.content, JTextField.class), "29");
                    toolbar.flushBeforeNavigate();
                    button(toolbar.getPanel(), "Undo").doClick();
                    assertEquals("10", find(detached.content, JTextField.class).getText());
                } finally {
                    toolbar.onDisconnect();
                }
            }
        });
    }

    /** From another tab: any page opens floating, without changing the page shown in Tuning. */
    @Test
    void pagesOpenByNameCentredOnTheConsole() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture fixture = new Fixture(ini, config)) {
                Window owner = mock(Window.class);
                when(owner.getBounds()).thenReturn(new Rectangle(100, 50, 1000, 800));
                fixture.workspace.restore(owner);
                fixture.select("first");

                assertTrue(fixture.workspace.openPanel("curve"));
                assertEquals(1, fixture.windows.size());
                FakeWindow curve = fixture.windows.get(0);
                assertEquals("Curve", curve.title);
                Rectangle bounds = curve.bounds;
                assertEquals(new Point(100 + (1000 - bounds.width) / 2, 50 + (800 - bounds.height) / 2),
                    bounds.getLocation(), "centred on the console");
                assertEquals("first", fixture.primary.getCurrentKey(), "Tuning keeps its page");
                assertEquals("curve", config.getChild("panel0").getProperty("key"), "restored like a detached page");

                int raised = curve.raised;
                assertTrue(fixture.workspace.openPanel("curve"));
                assertEquals(1, fixture.windows.size(), "one window per page");
                assertEquals(raised + 1, curve.raised, "the open window comes to the front");

                assertTrue(fixture.workspace.openPanel("second"));
                assertEquals("Second", fixture.windows.get(1).title, "several pages at once");
                assertFalse(curve.disposed);

                assertFalse(fixture.workspace.openPanel("missing"), "not in this INI");
                assertFalse(fixture.workspace.openPanel(null));
                assertEquals(2, fixture.windows.size());
            }
        });
    }

    /** A setting found by the settings search: its page opens with that row marked. */
    @Test
    void pageOpensAtASetting() throws Throwable {
        IniFileModel ini = ini();
        AtomicReference<Fixture> fixture = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            fixture.set(new Fixture(ini, new Node()));
            assertTrue(fixture.get().workspace.openPanel("second", "mode"));
        });
        SwingUtilities.invokeAndWait(() -> {
            try (Fixture opened = fixture.get()) {
                JComponent marked = null;
                for (Component component : UiUtils.getAllComponents(opened.windows.get(0).content)) {
                    if (component instanceof JComponent
                        && "mode".equals(((JComponent) component).getClientProperty("rusefi.fieldKey"))) {
                        marked = (JComponent) component;
                    }
                }
                assertNotNull(marked, "the page shows the setting");
                assertTrue(marked.getBorder().getClass().getName().endsWith("FieldHighlight$Mark"),
                    "and marks its row: " + marked.getBorder());
            }
        });
    }

    @Test
    void pageOpensWhereItWasLeftAndNotWithoutATune() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture first = new Fixture(ini, config)) {
                first.workspace.openPanel("first");
                first.windows.get(0).move(new Rectangle(210, 130, 640, 410));
            }
            try (Fixture second = new Fixture(ini, roundTrip(config))) {
                second.workspace.openPanel("first");
                assertEquals(new Rectangle(210, 130, 640, 410), second.windows.get(0).bounds);
                assertFalse(second.windows.get(0).packToContent, "Restored windows keep their saved size");

                second.primary.reset();
                assertTrue(second.windows.get(0).disposed);
                assertFalse(second.workspace.openPanel("second"), "nothing to edit before a tune is loaded");
                assertEquals(1, second.windows.size());
            }
        });
    }

    @Test
    void layoutSurvivesSerializationAndShutdownButExplicitCloseRemovesPanel() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture first = new Fixture(ini, config)) {
                first.select("first");
                first.workspace.detachCurrentPanel();
                first.workspace.detachCurrentPanel();
                assertEquals(1, first.windows.size(), "One window per page");
                first.windows.get(0).move(new Rectangle(210, 130, 640, 410));
                first.select("curve");
                first.workspace.detachCurrentPanel();
            }
            assertEquals(2, config.getIntProperty("count", 0), "App shutdown retains the open list");
            Node restored = roundTrip(config);
            try (Fixture second = new Fixture(ini, restored)) {
                second.workspace.restoreWindows();
                assertEquals(2, second.windows.size());
                assertEquals(new Rectangle(210, 130, 640, 410), second.windows.get(0).bounds);
                assertEquals("First", second.windows.get(0).title);
                assertEquals("Curve", second.windows.get(1).title);
                second.windows.get(0).close.run();
                assertEquals(1, restored.getIntProperty("count", 0));
                assertEquals("curve", restored.getChild("panel0").getProperty("key"));
                assertTrue(second.windows.get(0).disposed);
            }
        });
    }

    @Test
    void resetAndMissingPagesSuspendWindowsWithoutForgettingTheirLayout() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            try (Fixture fixture = new Fixture(ini, config)) {
                fixture.select("first");
                fixture.workspace.detachCurrentPanel();
                fixture.primary.reset();
                assertTrue(fixture.windows.get(0).disposed);
                assertEquals(1, config.getIntProperty("count", 0));
                IniFileModel other = mock(IniFileModel.class);
                fixture.primary.update((String) null, other, initialImage());
                assertEquals(1, fixture.windows.size(), "Do not open a page absent from the new INI");
                fixture.primary.update((String) null, ini, initialImage());
                assertEquals(2, fixture.windows.size(), "Restore when a compatible tune is available");
                assertEquals("10", find(fixture.windows.get(1).content, JTextField.class).getText());
            }
        });
    }

    /** [tag:table_window_fit] */
    @Test
    void windowsFitTheirContentUnlessThePreviewIsOn() throws Throwable {
        IniFileModel ini = ini();
        Node tableSettings = new Node();
        Fixture[] fixture = new Fixture[1];
        FakeWindow[] windows = new FakeWindow[2];
        try {
            SwingUtilities.invokeAndWait(() -> {
                fixture[0] = new Fixture(ini, new Node(), tableSettings,
                    Collections.singletonList(new Rectangle(0, 0, 1280, 960)));
                fixture[0].select("table");
                fixture[0].workspace.detachCurrentPanel();
                fixture[0].select("curve");
                fixture[0].workspace.detachCurrentPanel();
                windows[0] = fixture[0].windows.get(0);
                windows[1] = fixture[0].windows.get(1);
                assertTrue(windows[0].fits.isEmpty(), "A fresh window is packed instead");
                viewSegment(windows[0], "Both").doClick();
            });
            // The workspace reacts to the change on a later event.
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(Collections.singletonList(true), windows[0].fits,
                    "The window where the preview was switched on may grow to show it");
                assertTrue(windows[1].fits.isEmpty(), "Other windows keep their size while the preview is on");
                assertTrue(viewSegment(fixture[0].windows.get(0), "Both").isSelected());
                viewSegment(windows[0], "Table").doClick();
            });
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(Arrays.asList(true, false), windows[0].fits, "Without the preview it shrinks");
                assertEquals(Collections.singletonList(false), windows[1].fits, "Every window shrinks to its content");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> fixture[0].close());
        }
    }

    @Test
    void restoredWindowsAreNoTallerThanTheirContentUnlessThePreviewIsOn() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node config = new Node();
            Node tableSettings = new Node();
            List<Rectangle> screens = Collections.singletonList(new Rectangle(0, 0, 1280, 960));
            try (Fixture first = new Fixture(ini, config, tableSettings, screens)) {
                first.workspace.openPanel("table");
                first.windows.get(0).move(new Rectangle(210, 130, 640, 900));
            }
            try (Fixture second = new Fixture(ini, config, tableSettings, screens)) {
                second.workspace.openPanel("table");
                assertEquals(Collections.singletonList(false), second.windows.get(0).fits,
                    "A restored window shrinks to its content but never grows past its saved size");
            }
            tableSettings.setBoolProperty(TuningTableView.PREVIEW_PROPERTY, true);
            try (Fixture third = new Fixture(ini, config, tableSettings, screens)) {
                third.workspace.openPanel("table");
                assertTrue(third.windows.get(0).fits.isEmpty(), "The preview fills the saved size");
            }
        });
    }

    @Test
    void heightFitsContentShrinkingAlwaysAndGrowingOnlyWhenAsked() {
        List<Rectangle> screens = Collections.singletonList(new Rectangle(0, 0, 1280, 960));
        Rectangle tall = new Rectangle(100, 50, 700, 800);
        assertEquals(new Rectangle(100, 50, 700, 450), CalibrationPanelWorkspace.fitHeight(tall, 450, false, screens));
        assertEquals(new Rectangle(100, 50, 700, 450), CalibrationPanelWorkspace.fitHeight(tall, 450, true, screens));
        Rectangle shortWindow = new Rectangle(100, 50, 700, 300);
        assertEquals(shortWindow, CalibrationPanelWorkspace.fitHeight(shortWindow, 450, false, screens),
            "A window the user made shorter keeps its size");
        assertEquals(new Rectangle(100, 50, 700, 450), CalibrationPanelWorkspace.fitHeight(shortWindow, 450, true, screens));
        assertEquals(new Rectangle(100, 0, 700, 960), CalibrationPanelWorkspace.fitHeight(shortWindow, 2000, true, screens),
            "Growing stops at the screen");
    }

    /** "Table", "Both" or "3D" on the table's view switch. */
    private static JToggleButton viewSegment(FakeWindow window, String text) {
        JToggleButton toggle = findToggle(window.content, text);
        assertNotNull(toggle, "no " + text + " segment");
        return toggle;
    }

    private static JToggleButton findToggle(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JToggleButton && text.equals(((JToggleButton) component).getText())) {
                return (JToggleButton) component;
            }
            if (component instanceof Container) {
                JToggleButton found = findToggle((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void restoredBoundsFitAvailableMonitorsIncludingNegativeOrigins() {
        List<Rectangle> screens = Arrays.asList(new Rectangle(0, 0, 1920, 1040), new Rectangle(-1280, 0, 1280, 984));
        assertEquals(new Rectangle(-1200, 100, 800, 600),
            CalibrationPanelWorkspace.fitBounds(new Rectangle(-1200, 100, 800, 600), screens));
        assertEquals(new Rectangle(1120, 440, 800, 600),
            CalibrationPanelWorkspace.fitBounds(new Rectangle(4000, 3000, 800, 600), screens));
        assertEquals(new Rectangle(0, 0, 1920, 1040),
            CalibrationPanelWorkspace.fitBounds(new Rectangle(0, 0, 4000, 3000), screens));
    }

    private static final class Fixture implements AutoCloseable {
        final UIContext context = new UIContext();
        final IniFileModel ini;
        final List<FakeWindow> windows = new ArrayList<>();
        final CalibrationPanelWorkspace workspace;
        final CalibrationDialogWidget primary;

        Fixture(IniFileModel ini, Node config) {
            this(ini, config, Collections.singletonList(new Rectangle(0, 0, 1280, 960)));
        }

        Fixture(IniFileModel ini, Node config, List<Rectangle> screens) {
            this(ini, config, null, screens);
        }

        Fixture(IniFileModel ini, Node config, Node tableSettings, List<Rectangle> screens) {
            this.ini = ini;
            context.iniFileState.setIniFileModelForTest(ini);
            workspace = new CalibrationPanelWorkspace(context, config, tableSettings,
                (owner, title, content, close, split, canSplit, moved) -> {
                    FakeWindow window = new FakeWindow(title, content, close, split, canSplit, moved);
                    windows.add(window);
                    return window;
                }, () -> screens);
            primary = workspace.getPrimary();
            primary.update((String) null, ini, initialImage());
        }

        void select(String key) {
            primary.update(key, ini, primary.getWorkingImage());
        }

        public void close() {
            workspace.destroy();
            for (FakeWindow window : windows) {
                assertTrue(window.disposed);
            }
        }
    }

    private static final class FakeWindow implements CalibrationPanelWorkspace.PanelWindow {
        final String title;
        final JScrollPane content;
        final Runnable close;
        final Runnable split;
        final Consumer<Rectangle> moved;
        Rectangle bounds;
        boolean disposed;
        boolean canSplit;
        boolean packToContent;
        int raised;
        /** Each fitHeight call: whether it could grow the window. */
        final java.util.List<Boolean> fits = new java.util.ArrayList<>();

        FakeWindow(String title, JScrollPane content, Runnable close, Runnable split, boolean canSplit,
                   Consumer<Rectangle> moved) {
            this.title = title;
            this.content = content;
            this.bounds = new Rectangle(content.getPreferredSize());
            this.close = close;
            this.split = split;
            this.canSplit = canSplit;
            this.moved = moved;
        }

        void move(Rectangle bounds) {
            this.bounds = bounds;
            moved.accept(bounds);
        }

        public void show(boolean packToContent) { this.packToContent = packToContent; }
        public void toFront() { raised++; }
        public Rectangle getBounds() { return new Rectangle(bounds); }
        public void setBounds(Rectangle bounds) { this.bounds = new Rectangle(bounds); }
        public void setCanSplit(boolean canSplit) { this.canSplit = canSplit; }
        public void fitHeight(boolean grow) { fits.add(grow); }
        public void dispose() { disposed = true; }
    }

    private static Node roundTrip(Node node) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (XMLEncoder encoder = new XMLEncoder(bytes)) {
            encoder.writeObject(node);
        }
        try (XMLDecoder decoder = new XMLDecoder(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (Node) decoder.readObject();
        }
    }

    static <T extends Component> T find(Component component, Class<T> type) {
        if (type.isInstance(component)) {
            return type.cast(component);
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JButton button(JPanel panel, String text) {
        // buttons sit inside JoinedButtons groups, so search the whole toolbar
        return UiUtils.getAllComponents(panel).stream().filter(component -> component instanceof JButton)
            .map(component -> (JButton) component).filter(button -> text.equals(button.getAccessibleContext().getAccessibleName())).findFirst().get();
    }

    private static void edit(JTable table, int row, int column, String value) {
        table.changeSelection(row, column, false, false);
        assertTrue(table.editCellAt(row, column));
        ((JTextField) table.getEditorComponent()).setText(value);
        assertTrue(table.getCellEditor().stopCellEditing());
    }

    private static ConfigurationImage initialImage() {
        return ConfigurationImageTestHelper.newLittleEndian(new byte[]{10, 0, 0, 20, 1, 10, 2, 10, 1, 2, 3, 4});
    }

    private static IniFileModel exampleIni() throws Throwable {
        try (InputStream input = CalibrationPanelWorkspaceTest.class.getResourceAsStream("/26october.ini")) {
            RawIniFile raw = IniFileReaderUtil.read(input, "26october.ini");
            return IniFileReaderUtil.readIniFile(raw, "26october.ini", new IniFileMetaInfoImpl(raw));
        }
    }

    private static IniFileModel ini() throws Throwable {
        String fields = "field = \"Value\", value\nfield = \"Enabled\", enabled\nfield = \"Mode\", mode\n";
        String text = "[Constants]\npage = 1\n"
            + "value = scalar, U08, 0, \"\", 1, 0, 0, 100, 0\n"
            + "enabled = bits, U08, 1, [0:0], \"Disabled\", \"Enabled\"\n"
            + "mode = bits, U08, 2, [0:1], \"Alpha\", \"Beta\", \"Gamma\", \"Delta\"\n"
            + "otherValue = scalar, U08, 3, \"\", 1, 0, 0, 100, 0\n"
            + "x = array, U08, 4, [2], \"\", 1, 0, 0, 100, 0\n"
            + "y = array, U08, 6, [2], \"\", 1, 0, 0, 100, 0\n"
            + "z = array, U08, 8, [2x2], \"\", 1, 0, 0, 100, 0\n"
            + "[UserDefined]\ndialog = first, \"First\"\n" + fields
            + "dialog = second, \"Second\"\n" + fields
            + "dialog = other, \"Other\"\nfield = \"Other value\", otherValue\n"
            + "dialog = combined, \"Combined\"\nfield = \"Value\", value\npanel = first\npanel = curve\n"
            + "dialog = charts, \"Charts\"\npanel = table\npanel = curve\n"
            + "dialog = incomplete, \"Incomplete\"\npanel = first\npanel = missing\n"
            + "dialog = recursive, \"Recursive\"\npanel = first\npanel = recursive\n"
            + "dialog = untitledLeft, \"\"\nfield = \"Value\", value\n"
            + "dialog = untitled, \"\", xAxis\npanel = untitledLeft, West\npanel = second, East\n"
            + "[Menu]\nmenuDialog = main\nmenu = \"Setup\"\nsubMenu = untitled, \"Trigger\"\n"
            + "[TableEditor]\ntable = table, tableMap, \"Table\", 1\nxBins = x\nyBins = y\nzBins = z\n"
            + "[CurveEditor]\ncurve = curve, \"Curve\"\ncolumnLabel = \"X\", \"Y\"\n"
            + "xAxis = 0, 10, 5\nyAxis = 0, 10, 5\nxBins = x\nyBins = y\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(12);
        when(meta.getSignature()).thenReturn("detached-test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "detached-test.ini", meta);
    }
}
