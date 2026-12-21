package com.rusefi.ui;

import com.rusefi.core.ISensorCentral;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.WellKnownGauges;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.core.preferences.storage.PersistentConfiguration;
import com.rusefi.ui.widgets.AnyCommand;
import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.ui.widgets.EditIcon;
import com.rusefi.ui.widgets.StripBar;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.DetachedSensor;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import com.rusefi.ui.widgets.GaugeMenuSearch;
import com.rusefi.ui.widgets.SensorGauge;
import com.rusefi.ui.widgets.tune.IndicatorStrip;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;
import com.rusefi.ui.widgets.tune.MainMenuTreeWidget;
import com.rusefi.ui.widgets.tune.TuneControlIcons;
import com.rusefi.ui.widgets.tune.TuningToolbarWidget;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.Map;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;


/**
 * Date: 2/5/13
 * Andrey Belomutskiy, (c) 2013-2020
 *
 * @see GaugesGridElement
 */
public class GaugesPanel {
    private static final String[] DEFAULT_LAYOUT = {
        "RPMGauge",
        "internalMcuTemperatureGauge",
        "CLTGauge",
        "IATGauge",
        "TPSGauge",
        "MAPGauge",
        "lastErrorCodeGauge",
        "VBattGauge",
        "VSSGauge",
    };
    public static final String DISABLE_LOGS = "DISABLE_LOGS";
    private static final int DEFAULT_ROWS = 3;
    private static final int DEFAULT_COLUMNS = 3;
    static final String EDIT_DASHBOARD = "Edit dashboard";
    static final String EDIT_LAYOUT = "Arrange gauges";
    static final String DONE_EDITING = "Done";
    static final String UNDO = "Undo";
    static final String REDO = "Redo";
    static final String RESET_ARRANGE = "Reset";
    static final String RESET_LAYOUT = "Reset Layout";
    static final String SAVE_LAYOUT = "Save layout…";
    static final String LOAD_LAYOUT = "Load layout…";
    static final String RESET = "Reset layout…";
    static final String INDICATORS = "Indicators";
    static final String POP_OUT = "Pop out gauges";
    static final String POPPED_OUT = "The gauges are in their own window.";
    static final String SHOW_WINDOW = "Show window";
    static final String FULL_SCREEN = "Full screen";
    static final String FULL_SCREEN_NOTICE = "The gauges are full screen.";
    static final int MENU_WIDTH = 260;
    static final String INDICATORS_HIDDEN =
        "The indicators are hidden. Go to View > Indicators to show them.";

    private final JPanel content = new JPanel(new BorderLayout());
    private final GaugesGrid gauges;
    private final FreeGaugeArea freeArea;
    private final JPanel layoutArea = new JPanel(new BorderLayout());
    /** The grid or the free layout: on the tab in {@link #layoutArea}, or in {@link #gaugesWindow}. */
    private final JPanel gaugeArea = new JPanel(new BorderLayout());
    /** [tag:gauges_window] The gauges' own window while they are popped out; null while they are on the tab. */
    private GaugesWindow gaugesWindow;
    /** Stands in for the gauges on the tab while they are in their window. */
    private final JPanel poppedOutNotice = new JPanel(new GridBagLayout());
    private final JButton popOutButton = TuneControlIcons.iconButton(POP_OUT,
        TuneControlIcons.popOut(TuneControlIcons.TOOLBAR_SIZE),
        "Move the gauges into a window of their own, e.g. for a second screen");
    private final JComponent popOutGroup = new JoinedButtons(popOutButton);
    private final JButton fullScreenButton = TuneControlIcons.iconButton(FULL_SCREEN,
        TuneControlIcons.fullScreen(TuneControlIcons.TOOLBAR_SIZE),
        "Show only the gauges, on the whole screen, e.g. on a tablet during runs (F11; Esc leaves)");
    /** [tag:gauges_full_screen] The gauges on a whole screen; null while they are on the tab or in their window. */
    private GaugesFullScreen fullScreen;
    /** Stands where the gauges were, on the tab or in their window, while they are full screen. */
    private JComponent fullScreenNotice;
    /** The toolbar's command row and its right-hand part, the layout controls that travel with the gauges. */
    private JPanel commandRow;
    private JPanel layoutControls;
    /** Opens a window asked for at start-up once the tab is in the console window, and that is on screen. */
    private final java.awt.event.HierarchyListener consoleWatcher = e -> {
        if ((e.getChangeFlags() & (java.awt.event.HierarchyEvent.PARENT_CHANGED
            | java.awt.event.HierarchyEvent.SHOWING_CHANGED)) != 0) {
            applyGaugesWindow();
        }
    };
    private Window watchedConsole;
    /*
     * Dashboard editing lives in one "Edit dashboard" menu; the toolbar only shows the current
     * layout and, while gauges are being arranged, Undo / Redo / Reset and a Done button to leave that mode.
     */
    private final JPopupMenu editMenu = new JPopupMenu();
    private final JRadioButtonMenuItem gridModeItem = new JRadioButtonMenuItem("Grid layout");
    private final JRadioButtonMenuItem freeModeItem = new JRadioButtonMenuItem("Free layout");
    private final JMenu gridSizeMenu = new JMenu("Grid size");
    private final JMenuItem addGaugeItem = new JMenuItem("Add gauge…");
    private final JMenu templatesMenu = new JMenu("Gauge templates");
    private final JMenuItem editLayoutItem = new JMenuItem(EDIT_LAYOUT);
    private final JMenu indicatorsMenu = new JMenu(INDICATORS);
    /** Stands in for {@link #indicatorsMenu} while View > Indicators is off, and says how to turn them on. */
    private final JMenuItem indicatorsHiddenItem = new JMenuItem(INDICATORS);
    private final JButton editDashboardButton = new JButton(EDIT_DASHBOARD, new EditIcon());
    private final JButton doneEditingButton = new JButton(DONE_EDITING);
    private final JButton undoButton = TuneControlIcons.iconButton(UNDO,
        TuneControlIcons.undo(TuneControlIcons.TOOLBAR_SIZE), "Take back the last layout change (Ctrl+Z)");
    private final JButton redoButton = TuneControlIcons.iconButton(REDO,
        TuneControlIcons.redo(TuneControlIcons.TOOLBAR_SIZE), "Put back the last undone layout change (Ctrl+Y)");
    private final JButton resetArrangeButton = new JButton(RESET_ARRANGE);
    private final JLabel layoutModeLabel = new JLabel();
    private final JPanel tuneControls = new JPanel(new BorderLayout());
    private final Node config;
    private final UIContext uiContext;
    /** Tracked so we can call destroy() before replacing on grid resize. */
    private final List<GaugesGridElement> gaugeElements = new ArrayList<>();
    private final ISensorCentral.ListenerToken rpmDemandToken;
    private final IndicatorStrip indicatorStrip;
    /** The toolbar above the gauges; the indicator strip is its last row while docked at the top. */
    private JPanel toolbar;
    /** Holds the indicator strip while it is docked at the bottom. */
    private final StripBar southBar = new StripBar() {
        @Override
        protected void paintComponent(Graphics g) {
            if (!hasShownStrip()) {
                return;
            }
            // the toolbar's colour, with the divider on the side facing the gauges
            Color background = UIManager.getColor("Console.Toolbar.background");
            g.setColor(background != null ? background : getBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
            Color line = UIManager.getColor("Separator.foreground");
            g.setColor(line != null ? line : Color.LIGHT_GRAY);
            g.drawLine(0, 0, getWidth(), 0);
        }
    };
    /** Hold the indicator strip while it is docked at the left or right of the gauges. */
    private final StripBar westBar = new StripBar(BoxLayout.X_AXIS);
    private final StripBar eastBar = new StripBar(BoxLayout.X_AXIS);
    private final Runnable viewListener = this::applyViewSettings;
    /** {@link #content} under the strips' grip and drop zones; what the tab shows. */
    private final JLayer<JComponent> dragLayer;
    /** This tab's copy of the indicator strip, as the window of a detached strip sees it. */
    private final StripWindows.Host indicatorsHost = new StripWindows.Host() {
        @Override
        public JComponent getStripContent() {
            return indicatorStrip.getContent();
        }

        @Override
        public void hostingChanged() {
            indicatorStrip.setActive(active || uiContext.stripWindows.isHosting(this));
        }

        @Override
        public StripDragLayer getDropTarget() {
            return (StripDragLayer) dragLayer.getUI();
        }
    };
    /** The Tuning tab's page menu; a page picked here opens in its own window over the gauges. */
    private final MainMenuTreeWidget settingsMenu;
    /** The settings menu and the gauges; which one is left follows View > Gauges settings menu. */
    private final SideMenuSplit menuSplit;
    /** Pinned beside the gauges, or waiting at the edge to slide out over them [tag:auto_hide_menu]. */
    private final AutoHideMenu autoHideMenu;
    /** Opens a page (and a setting on it, or null) in a settings window; null until the console sets it. */
    private BiConsumer<String, String> pageOpener;
    /** The page last opened from the menu, for a search result that then names a setting on it. */
    private String openedPage;
    /** Greys out the pages the edited tune turns off, as the Tuning tab's menu does. */
    private final Consumer<com.opensr5.ConfigurationImage> menuRefresher;
    private RpmLabel rpmLabel;
    private boolean active;
    /** The gauges' right-click changes, for Ctrl+Z / Ctrl+Y ([tag:undo_timeline]). */
    private final GaugeEditHistory gaugeEdits;
    /** Null: the history counts while the gauges are on screen. */
    private Boolean undoAvailableForTests;

    public GaugesPanel(UIContext uiContext, final Node config) {
        this.uiContext = uiContext;
        gauges = new GaugesGrid(DEFAULT_ROWS, DEFAULT_COLUMNS);
        layoutArea.add(gaugeArea, BorderLayout.CENTER);
        // [tag:gauges_full_screen] F11 goes in and out, wherever the gauges are: tab, own window or full screen
        gaugeArea.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F11, 0), FULL_SCREEN_KEY);
        gaugeArea.getActionMap().put(FULL_SCREEN_KEY, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                toggleFullScreen();
            }
        });
        createPoppedOutNotice();
        this.config = config;
        freeArea = new FreeGaugeArea(uiContext, config, this::updateFreeControls);
        gaugeEdits = new GaugeEditHistory(uiContext.undoTimeline, config, this::rebuildSlot,
            () -> undoAvailableForTests != null ? undoAvailableForTests : layoutArea.isShowing());
        freeArea.setEditRecorder(gaugeEdits.recorder);
        uiContext.undoTimeline.register(gaugeEdits);
        rpmDemandToken = SensorCentral.getInstance().addListener(
            WellKnownGauges.RPMGauge.getOutputChannelName(), value -> { });
        rpmDemandToken.setActive(false);
        indicatorStrip = new IndicatorStrip(() -> uiContext.iniFileState.getIniFileModel(),
            uiContext.indicatorStripSettings);
        indicatorStrip.setStripMenu(menu -> StripMenus.addStripItems(menu, uiContext.viewSettings,
            ViewSettings.Strip.INDICATORS, IndicatorStrip.HIDE_STRIP, IndicatorStrip.HIDE_TOOLTIP,
            () -> uiContext.indicatorStripSettings.setStripVisible(false)));

        int rows = config.getIntProperty(GaugeLayout.ROWS, DEFAULT_ROWS);
        int columns = config.getIntProperty(GaugeLayout.COLUMNS, DEFAULT_COLUMNS);
        saveConfig(rows, columns);

        toolbar = createTopPanel();
        content.add(toolbar, BorderLayout.NORTH);
        showLayout();
        settingsMenu = new MainMenuTreeWidget(uiContext);
        settingsMenu.setOnSelect(page -> openPage(page.getKey(), null));
        settingsMenu.setOnSelectField(field -> openPage(openedPage, field));
        menuRefresher = settingsMenu::refreshExpressions;
        uiContext.addConfigImageListener(menuRefresher);
        JComponent menu = settingsMenu.getContentPane();
        menu.setMinimumSize(new Dimension(180, 0));
        layoutArea.setMinimumSize(new Dimension(0, 0));
        // [tag:menu_side_width] a wider window grows the gauges, never the menu
        menuSplit = new SideMenuSplit(menu, layoutArea, MENU_WIDTH, settingsMenu::setSeparatorOnRight);
        menuSplit.getSplitPane().setBorder(BorderFactory.createEmptyBorder());
        autoHideMenu = new AutoHideMenu(uiContext.viewSettings, ViewSettings.Menu.GAUGES, menuSplit, menu, layoutArea);
        settingsMenu.addHeaderButton(autoHideMenu.getPinButton());
        content.add(autoHideMenu.getComponent(), BorderLayout.CENTER);
        int rightInset = JoinedButtons.ROW_END_INSET - JoinedButtons.ROW_GAP;
        southBar.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, rightInset));
        content.add(southBar, BorderLayout.SOUTH);
        content.add(westBar, BorderLayout.WEST);
        content.add(eastBar, BorderLayout.EAST);
        uiContext.viewSettings.addListener(viewListener);
        applyViewSettings();
        // [tag:strip_drag] the indicator strip's grip and drop zones cover the whole tab
        dragLayer = StripDragLayer.wrap(content, uiContext.viewSettings, uiContext.stripWindows,
            () -> Collections.singletonMap(ViewSettings.Strip.INDICATORS, indicatorStrip.getContent()));
        // the settings menu's grip, in its header, moves it to the other side
        ((StripDragLayer) dragLayer.getUI()).setMenu(menu, settingsMenu.getGripSlot(),
            side -> uiContext.viewSettings.setMenuSide(ViewSettings.Menu.GAUGES, side));
        // a slid-out menu stays out while its grip is dragged
        autoHideMenu.setKeepOpen(((StripDragLayer) dragLayer.getUI())::isMenuDragged);
        // [tag:strip_window] a detached indicator strip may move into its window
        uiContext.stripWindows.register(ViewSettings.Strip.INDICATORS, indicatorsHost);
        // [tag:gauges_window] gauges popped out last time open in their window once the console shows
        dragLayer.addHierarchyListener(consoleWatcher);
        applyGaugesWindow();
    }

    private void createPoppedOutNotice() {
        JLabel message = new JLabel(POPPED_OUT);
        message.setFont(message.getFont().deriveFont(message.getFont().getSize2D() + 2f));
        JButton show = new JButton(SHOW_WINDOW);
        show.setToolTipText("Bring the gauges' window to the front");
        show.addActionListener(e -> {
            if (gaugesWindow != null) {
                gaugesWindow.toFront();
            }
        });
        JButton bringBack = new JButton(GaugesWindow.BRING_BACK);
        bringBack.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        bringBack.setToolTipText(GaugesWindow.BRING_BACK_TOOLTIP);
        bringBack.addActionListener(e -> uiContext.viewSettings.setGaugesInWindow(false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        buttons.setOpaque(false);
        buttons.add(show);
        buttons.add(bringBack);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.insets = new Insets(0, 0, 12, 0);
        poppedOutNotice.add(message, c);
        c.gridy = 1;
        c.insets = new Insets(0, 0, 0, 0);
        poppedOutNotice.add(buttons, c);
    }

    /**
     * [tag:gauges_window] Moves the gauges and their layout controls into their window or back, as
     * View > Gauges in own window says. A window asked for before the console is on screen waits for it.
     */
    private void applyGaugesWindow() {
        if (dragLayer == null || commandRow == null) {
            // still being built; the constructor applies it at the end
            return;
        }
        if (fullScreen != null) {
            // leaving full screen applies the window setting
            return;
        }
        boolean wanted = uiContext.viewSettings.isGaugesInWindow() && !GraphicsEnvironment.isHeadless();
        if (wanted && gaugesWindow == null) {
            Window console = SwingUtilities.getWindowAncestor(dragLayer);
            if (console == null || !console.isShowing()) {
                watchConsole(console);
                return;
            }
            gaugesWindow = new GaugesWindow(console, () -> uiContext.viewSettings.setGaugesInWindow(false),
                this::shrinkGaugesWindow, uiContext.viewSettings::setGaugesWindowBounds);
            gaugesWindow.setShrinkEnabled(GaugeLayout.isFreeMode(config));
            commandRow.remove(layoutControls);
            layoutArea.remove(gaugeArea);
            layoutArea.add(poppedOutNotice, BorderLayout.CENTER);
            popOutGroup.setVisible(false);
            gaugesWindow.show(layoutControls, gaugeArea,
                GaugesWindow.startBounds(uiContext.viewSettings.getGaugesWindowBounds(), console));
        } else if (!wanted && gaugesWindow != null) {
            GaugesWindow window = gaugesWindow;
            gaugesWindow = null;
            window.close();
            layoutArea.remove(poppedOutNotice);
            layoutArea.add(gaugeArea, BorderLayout.CENTER);
            commandRow.add(layoutControls, BorderLayout.EAST);
            popOutGroup.setVisible(true);
        } else {
            return;
        }
        applyGaugeActivity();
        for (JComponent changed : new JComponent[]{commandRow, layoutArea, gaugeArea}) {
            changed.revalidate();
            changed.repaint();
        }
    }

    /**
     * [tag:gauges_window] Shrink: the window fits the free gauges. The gauges keep their size in pixels and
     * their place on screen; the empty space around them goes, and the free layout is rescaled to the new
     * area, so the gauges also fill the tab once brought back.
     */
    void shrinkGaugesWindow() {
        if (gaugesWindow == null || !GaugeLayout.isFreeMode(config) || freeArea.getGaugeCount() == 0) {
            return;
        }
        // a round dial's rectangle may be mostly empty: measure what the gauges draw
        if (freeArea.isEditing()) {
            // trimming and fitting are one undo step
            freeArea.recordUndoForShrink();
        }
        freeArea.trimToDials();
        Rectangle2D.Double used = freeArea.usedBounds();
        Dimension before = innerSize(freeArea.getPanel());
        if (before.width <= 0 || before.height <= 0) {
            return;
        }
        Dimension wanted = new Dimension((int) Math.ceil(used.width * before.width),
            (int) Math.ceil(used.height * before.height));
        Point shift = new Point((int) Math.round(used.x * before.width), (int) Math.round(used.y * before.height));
        gaugesWindow.resizeArea(before, wanted, shift);
        Dimension after = innerSize(freeArea.getPanel());
        if (after.width <= 0 || after.height <= 0) {
            return;
        }
        freeArea.moveAndScale(used, (double) before.width / after.width, (double) before.height / after.height,
            false);
    }

    /** The part of the free area the gauges are laid out in, inside its border. */
    private static Dimension innerSize(JComponent area) {
        Insets insets = area.getInsets();
        return new Dimension(area.getWidth() - insets.left - insets.right,
            area.getHeight() - insets.top - insets.bottom);
    }

    private void watchConsole(Window console) {
        if (console == null || console == watchedConsole) {
            return;
        }
        watchedConsole = console;
        console.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                applyGaugesWindow();
            }
        });
    }

    /**
     * [tag:gauges_full_screen] The gauges, from the tab or their window, on the whole screen that holds
     * them. Arranging ends first: full screen is for watching. Does nothing while already full screen.
     */
    void toggleFullScreen() {
        if (fullScreen != null) {
            exitFullScreen();
        } else {
            enterFullScreen();
        }
    }

    private static final String FULL_SCREEN_KEY = "gaugesFullScreen.toggle";

    void enterFullScreen() {
        if (fullScreen != null) {
            return;
        }
        freeArea.setEditing(false);
        Container from = gaugeArea.getParent();
        Window screenOf = from == null ? null : SwingUtilities.getWindowAncestor(from);
        if (from != null) {
            from.remove(gaugeArea);
            fullScreenNotice = createFullScreenNotice();
            from.add(fullScreenNotice, BorderLayout.CENTER);
            from.revalidate();
            from.repaint();
        }
        fullScreen = new GaugesFullScreen(this::exitFullScreen);
        fullScreen.show(gaugeArea, screenOf);
        fullScreenButton.setEnabled(false);
        applyGaugeActivity();
        gaugeArea.revalidate();
        gaugeArea.repaint();
    }

    /** [tag:gauges_full_screen] Puts the gauges back where they came from: the tab or their window. */
    void exitFullScreen() {
        if (fullScreen == null) {
            return;
        }
        GaugesFullScreen leaving = fullScreen;
        fullScreen = null;
        leaving.close();
        if (fullScreenNotice != null) {
            Container notice = fullScreenNotice.getParent();
            if (notice != null) {
                notice.remove(fullScreenNotice);
                notice.add(gaugeArea, BorderLayout.CENTER);
                notice.revalidate();
                notice.repaint();
            }
            fullScreenNotice = null;
        }
        if (gaugeArea.getParent() == null) {
            // the place it came from went away meanwhile
            layoutArea.add(gaugeArea, BorderLayout.CENTER);
        }
        fullScreenButton.setEnabled(true);
        // View > Gauges in own window may have changed meanwhile
        applyGaugesWindow();
        applyGaugeActivity();
        gaugeArea.revalidate();
        gaugeArea.repaint();
    }

    private JComponent createFullScreenNotice() {
        JPanel notice = new JPanel(new GridBagLayout());
        JLabel message = new JLabel(FULL_SCREEN_NOTICE);
        message.setFont(message.getFont().deriveFont(message.getFont().getSize2D() + 2f));
        JButton exit = new JButton(GaugesFullScreen.EXIT);
        exit.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        exit.addActionListener(e -> exitFullScreen());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.insets = new Insets(0, 0, 12, 0);
        notice.add(message, c);
        c.gridy = 1;
        c.insets = new Insets(0, 0, 0, 0);
        notice.add(exit, c);
        return notice;
    }

    GaugesFullScreen getFullScreenForTests() {
        return fullScreen;
    }

    JButton getFullScreenButtonForTests() {
        return fullScreenButton;
    }

    JComponent getGaugeAreaForTests() {
        return gaugeArea;
    }

    /** Gauges in their window or full screen keep polling while another tab is open. */
    private boolean gaugesActive() {
        return active || gaugesWindow != null || fullScreen != null;
    }

    private void applyGaugeActivity() {
        boolean polling = gaugesActive();
        for (GaugesGridElement element : gaugeElements) {
            element.setActive(polling);
        }
        freeArea.setActive(polling);
    }

    /** Where this tab's dialogs open: over the gauges' window while they are in it. */
    private Component dialogParent() {
        if (fullScreen != null) {
            return fullScreen.dialogParent();
        }
        return gaugesWindow != null ? gaugesWindow.dialogParent() : content;
    }

    GaugesWindow getGaugesWindowForTests() {
        return gaugesWindow;
    }

    JComponent getPoppedOutNoticeForTests() {
        return poppedOutNotice;
    }

    JButton getPopOutButtonForTests() {
        return popOutButton;
    }

    boolean isPollingGaugesForTests() {
        return gaugesActive();
    }

    JComponent getLayoutAreaForTests() {
        return layoutArea;
    }

    @NotNull
    private JPanel createTopPanel() {
        // white toolbar with a divider below, matching the status strip at the bottom (WarningPanel)
        JPanel toolbar = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Color background = UIManager.getColor("Console.Toolbar.background");
                g.setColor(background != null ? background : getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                Color line = UIManager.getColor("Separator.foreground");
                g.setColor(line != null ? line : Color.LIGHT_GRAY);
                g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
            }
        };
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.Y_AXIS));
        // same right inset as the tab row above, so Edit dashboard stacks under Launch Wizard
        int rightInset = JoinedButtons.ROW_END_INSET - JoinedButtons.ROW_GAP;
        // [tag:tune_controls_position] Burn sits where it does on the Tuning tab
        toolbar.setBorder(BorderFactory.createEmptyBorder(TuningToolbarWidget.CONTROLS_TOP, 0, 7, rightInset));

        commandRow = new JPanel(new BorderLayout());
        commandRow.setOpaque(false);
        commandRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        JPanel left = createLeftTopPanel();
        JPanel right = createRightTopPanel();
        layoutControls = right;
        left.setOpaque(false);
        right.setOpaque(false);
        // Burn / Discard / Undo / Redo for settings windows opened from here (Ctrl+K); first and never
        // hidden so they keep the Tuning tab's position. The row's own gap supplies the rest of CONTROLS_LEFT.
        tuneControls.setOpaque(false);
        tuneControls.setBorder(BorderFactory.createEmptyBorder(0,
            TuningToolbarWidget.CONTROLS_LEFT - JoinedButtons.ROW_GAP, 0, 0));
        tuneControls.add(TuningToolbarWidget.createPlaceholderControls(), BorderLayout.CENTER);
        commandRow.add(tuneControls, BorderLayout.WEST);
        commandRow.add(left, BorderLayout.CENTER);
        commandRow.add(right, BorderLayout.EAST);
        toolbar.add(commandRow);

        // the indicator chips, under the command bar; the strip's 6px gap plus 2 lines them up with the RPM label
        // placeIndicators adds it to the toolbar or the bottom bar
        indicatorStrip.getContent().setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 0));
        return toolbar;
    }

    private void applyViewSettings() {
        placeIndicators();
        autoHideMenu.apply();
        applyGaugesWindow();
    }

    /** Docks the indicator strip where View > Indicators position says: under the command bar, or at an edge. */
    private void placeIndicators() {
        JComponent indicators = indicatorStrip.getContent();
        Map<ViewSettings.Strip, JComponent> strips = Collections.singletonMap(ViewSettings.Strip.INDICATORS, indicators);
        ViewSettings view = uiContext.viewSettings;
        Supplier<Color> background = () -> UIManager.getColor("Console.Toolbar.background");
        toolbar.remove(indicators);
        indicatorStrip.setOneRowWhenFiltered(StripDock.isRowEdge(view.getEdge(ViewSettings.Strip.INDICATORS)));
        for (JComponent strip : StripDock.componentsAt(ViewSettings.Edge.TOP, strips, view, background)) {
            toolbar.add(strip);
        }
        southBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.BOTTOM, strips, view, background)
            .toArray(new JComponent[0]));
        westBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.LEFT, strips, view, background)
            .toArray(new JComponent[0]));
        eastBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.RIGHT, strips, view, background)
            .toArray(new JComponent[0]));
        toolbar.revalidate();
        toolbar.repaint();
    }

    StripBar getSouthBarForTests() {
        return southBar;
    }

    StripBar getWestBarForTests() {
        return westBar;
    }

    StripBar getEastBarForTests() {
        return eastBar;
    }

    @NotNull
    private JPanel createRightTopPanel() {
        JPanel rightUpperPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, JoinedButtons.ROW_GAP, 0));

        layoutModeLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        rightUpperPanel.add(layoutModeLabel);

        // shown only while gauges are being arranged; return focus to the editor so its keys keep working
        undoButton.addActionListener(e -> {
            freeArea.undo();
            freeArea.getEditor().requestFocusInWindow();
        });
        redoButton.addActionListener(e -> {
            freeArea.redo();
            freeArea.getEditor().requestFocusInWindow();
        });
        resetArrangeButton.setToolTipText("Return to the grid you started from; Undo brings your arrangement back");
        resetArrangeButton.addActionListener(e -> {
            freeArea.resetToGrid();
            freeArea.getEditor().requestFocusInWindow();
        });
        // icon-only Undo / Redo as on the tune controls; Reset keeps its words
        Dimension square = new Dimension(JoinedButtons.HEIGHT, JoinedButtons.HEIGHT);
        undoButton.setPreferredSize(square);
        redoButton.setPreferredSize(square);
        rightUpperPanel.add(new JoinedButtons(undoButton, redoButton, resetArrangeButton));

        // shown only while gauges are being arranged: the way out of that mode (Esc works too)
        // a plain button (not a JoinedButtons group) so it shows and hides in step with the editor
        doneEditingButton.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        doneEditingButton.setToolTipText("Finish arranging gauges (Esc)");
        doneEditingButton.setPreferredSize(new Dimension(
            doneEditingButton.getPreferredSize().width + 24, JoinedButtons.HEIGHT));
        doneEditingButton.addActionListener(e -> freeArea.setEditing(false));
        rightUpperPanel.add(doneEditingButton);

        gridModeItem.setToolTipText("Gauges fill a grid of rows and columns");
        freeModeItem.setToolTipText("Gauges can be placed anywhere and sized individually; the grid is kept");
        ButtonGroup modeGroup = new ButtonGroup();
        modeGroup.add(gridModeItem);
        modeGroup.add(freeModeItem);
        gridModeItem.addActionListener(e -> setFreeMode(false));
        freeModeItem.addActionListener(e -> setFreeMode(true));
        editMenu.add(gridModeItem);
        editMenu.add(freeModeItem);
        editMenu.addSeparator();

        gridSizeMenu.setToolTipText("Choose the number of gauge rows and columns");
        gridSizeMenu.add(new SizeSelectorPanel((row, column) -> {
            System.out.println("new size " + row + "/" + column);
            // close the whole menu once a size is picked
            MenuSelectionManager.defaultManager().clearSelectedPath();
            setSensorGridDimensions(row, column);
        }));
        editMenu.add(gridSizeMenu);

        addGaugeItem.setToolTipText("Add a gauge to the free layout: choose its style, then its channel");
        addGaugeItem.addActionListener(e ->
            createAddGaugeMenu().show(editDashboardButton, 0, editDashboardButton.getHeight()));
        editMenu.add(addGaugeItem);
        editLayoutItem.setToolTipText("Move, resize, stack and remove gauges");
        editLayoutItem.addActionListener(e -> freeArea.setEditing(true));
        editMenu.add(editLayoutItem);
        templatesMenu.setToolTipText("Rename or delete saved gauge looks; save one by right-clicking a gauge while arranging");
        templatesMenu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                fillTemplatesMenu(templatesMenu);
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        editMenu.add(templatesMenu);
        editMenu.addSeparator();

        // the same menu as right-clicking the indicator strip, filled when opened since it lists the hidden chips
        indicatorsMenu.setToolTipText("Filter the indicators, show hidden ones or reset their order; drag a chip to move it");
        indicatorsMenu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                indicatorsMenu.removeAll();
                indicatorStrip.fillMenu(indicatorsMenu, null);
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        editMenu.add(indicatorsMenu);
        indicatorsHiddenItem.setToolTipText("The indicators are hidden; show them from the View menu");
        indicatorsHiddenItem.addActionListener(e -> JOptionPane.showMessageDialog(dialogParent(), INDICATORS_HIDDEN,
            INDICATORS, JOptionPane.INFORMATION_MESSAGE));
        editMenu.add(indicatorsHiddenItem);
        editMenu.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                updateIndicatorsItems();
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
            }
        });
        updateIndicatorsItems();
        editMenu.addSeparator();

        JMenuItem saveLayout = new JMenuItem(SAVE_LAYOUT);
        saveLayout.setToolTipText("Save the gauge layout and graph settings to a file");
        saveLayout.addActionListener(e -> chooseLayoutFile(true));
        editMenu.add(saveLayout);

        JMenuItem loadLayout = new JMenuItem(LOAD_LAYOUT);
        loadLayout.setToolTipText("Replace the gauge layout with a saved one");
        loadLayout.addActionListener(e -> chooseLayoutFile(false));
        editMenu.add(loadLayout);

        JMenuItem resetLayout = new JMenuItem(RESET);
        resetLayout.setToolTipText("Grid: return to the default gauges. Free: return to the grid you started from");
        resetLayout.addActionListener(e -> confirmResetLayout());
        editMenu.add(resetLayout);

        editDashboardButton.setIconTextGap(8);
        editDashboardButton.setToolTipText("Layout, gauges and saved dashboards");
        editDashboardButton.addActionListener(e ->
            editMenu.show(editDashboardButton, 0, editDashboardButton.getHeight()));
        popOutButton.setPreferredSize(new Dimension(JoinedButtons.HEIGHT, JoinedButtons.HEIGHT));
        popOutButton.addActionListener(e -> uiContext.viewSettings.setGaugesInWindow(true));
        rightUpperPanel.add(popOutGroup);
        // [tag:gauges_full_screen] travels with the layout controls into the gauges' window
        fullScreenButton.setPreferredSize(new Dimension(JoinedButtons.HEIGHT, JoinedButtons.HEIGHT));
        fullScreenButton.addActionListener(e -> enterFullScreen());
        rightUpperPanel.add(new JoinedButtons(fullScreenButton));
        rightUpperPanel.add(new JoinedButtons(editDashboardButton));

        return rightUpperPanel;
    }

    private void updateIndicatorsItems() {
        boolean shown = uiContext.indicatorStripSettings.isStripVisible();
        indicatorsMenu.setVisible(shown);
        indicatorsHiddenItem.setVisible(!shown);
    }

    JMenuItem getIndicatorsHiddenItemForTests() {
        return indicatorsHiddenItem;
    }

    private void chooseLayoutFile(boolean save) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(save ? "Save Gauge Layout" : "Load Gauge Layout");
        chooser.setFileFilter(new FileNameExtensionFilter("Gauge layouts (*.gauges)", "gauges"));
        if (save) {
            chooser.setSelectedFile(new File("dashboard.gauges"));
        }
        int result = save ? chooser.showSaveDialog(dialogParent()) : chooser.showOpenDialog(dialogParent());
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        if (save && !file.getName().toLowerCase(Locale.ROOT).endsWith(".gauges")) {
            file = new File(file.getPath() + ".gauges");
        }
        if (save && file.exists() && JOptionPane.showConfirmDialog(dialogParent(),
            "Replace " + file.getName() + "?", "Save Gauge Layout",
            JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            if (save) {
                saveLayout(file.toPath());
            } else {
                loadLayout(file.toPath());
                PersistentConfiguration.getConfig().save();
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(dialogParent(), "Could not " + (save ? "save" : "load")
                + " gauge layout: " + e.getMessage(), "Gauge Layout", JOptionPane.ERROR_MESSAGE);
        }
    }

    // Package-private so tests exercise the same file operations as the chooser.
    void saveLayout(Path file) throws IOException {
        GaugeLayout.save(file, config, uiContext.indicatorStripSettings);
    }

    void loadLayout(Path file) throws IOException {
        Node layout = GaugeLayout.load(file);
        // the indicator strip travels with the layout but is kept apart from the gauges
        Object indicators = layout.getConfig().remove(IndicatorStripSettings.NODE);
        if (indicators instanceof Node) {
            uiContext.indicatorStripSettings.replaceWith((Node) indicators);
        }
        // Leave warning and command preferences intact; discard old, including hidden, slots.
        // A version 1 file has no free layout, so it returns to Grid.
        config.getConfig().keySet().removeIf(key -> key.matches("element_\\d+") || key.equals(GaugeLayout.MODE));
        GaugeLayout.clearFreeLayout(config);
        config.getConfig().putAll(layout.getConfig());
        if (!GaugeLayout.isFreeMode(config)) {
            GaugeLayout.clearFreeLayout(config);
        }
        showLayout();
    }

    @NotNull
    private JPanel createLeftTopPanel() {
        JPanel leftUpperPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        rpmLabel = new RpmLabel(uiContext, 2);
        leftUpperPanel.add(rpmLabel.getContent());
        AnyCommand command = AnyCommand.createField(uiContext, config, false, false);
        leftUpperPanel.add(command.getContent());
        return leftUpperPanel;
    }

    private void confirmResetLayout() {
        String question = GaugeLayout.isFreeMode(config)
            ? "Undo all free layout changes and return to the grid you started from?"
            : "Replace the gauges with the default " + DEFAULT_ROWS + "x" + DEFAULT_COLUMNS + " layout?";
        if (JOptionPane.showConfirmDialog(dialogParent(), question, RESET_LAYOUT,
            JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            resetLayout();
        }
    }

    /**
     * Grid: the default gauges in the default grid, each shown as a round gauge.
     * Free: a fresh copy of the current grid, which Free mode never changes, so this
     * undoes every free-layout edit and stays in Free mode; while arranging, Undo reverts it.
     */
    // Package-private so tests reset without the confirmation dialog.
    void resetLayout() {
        if (GaugeLayout.isFreeMode(config)) {
            freeArea.resetToGrid();
            return;
        }
        config.getConfig().keySet().removeIf(key -> key.matches("element_\\d+"));
        saveConfig(DEFAULT_ROWS, DEFAULT_COLUMNS);
        showLayout();
    }

    private void setSensorGridDimensions(int rows, int columns) {
        saveConfig(rows, columns);
        showLayout();
    }

    /** Switches between the grid and the free layout; Free always starts from the current grid. */
    void setFreeMode(boolean free) {
        if (free == GaugeLayout.isFreeMode(config)) {
            return;
        }
        if (free) {
            GaugeLayout.seedFreeFromGrid(config);
        } else {
            GaugeLayout.clearFreeLayout(config);
        }
        config.setProperty(GaugeLayout.MODE, free ? GaugeLayout.MODE_FREE : GaugeLayout.MODE_GRID);
        showLayout();
    }

    boolean isFreeMode() {
        return GaugeLayout.isFreeMode(config);
    }

    /** Rebuilds the gauges of the current mode from the configuration. */
    private void showLayout() {
        // the slots are renumbered or replaced, so their steps no longer apply
        if (gaugeEdits != null) {
            gaugeEdits.clear();
        }
        // Destroy old elements before discarding them so their ConnectionStatusLogic
        // listeners are removed and their widgets can be garbage-collected.
        for (GaugesGridElement element : gaugeElements) {
            element.destroy();
        }
        gaugeElements.clear();
        gaugeArea.removeAll();
        freeArea.destroy();

        boolean free = GaugeLayout.isFreeMode(config);
        if (free) {
            freeArea.setActive(gaugesActive());
            freeArea.rebuild(getDefaultLayout());
        } else {
            freeArea.setEditing(false);
            showGrid(config.getIntProperty(GaugeLayout.ROWS, DEFAULT_ROWS),
                config.getIntProperty(GaugeLayout.COLUMNS, DEFAULT_COLUMNS));
        }
        gaugeArea.add(free ? freeArea.getPanel() : gauges.panel, BorderLayout.CENTER);
        updateFreeControls();
        gaugeArea.revalidate();
        gaugeArea.repaint();
    }

    private void showGrid(int rows, int columns) {
        gauges.setLayout(rows, columns);

        List<String> defaultLayout = getDefaultLayout();
        for (int i = 0; i < rows * columns; i++) {
            // sometimes grid is quite large so we shall be careful with default sensor index
            String defaultGaugeName = defaultLayout.get(Math.min(i, defaultLayout.size() - 1));
            GaugesGridElement element = GaugesGridElement.create(uiContext,
                config.getChild(GaugeLayout.GRID_ELEMENT + i), defaultGaugeName);
            element.setEditRecorder(gaugeEdits.recorder);
            element.setActive(gaugesActive());
            gaugeElements.add(element);
            gauges.panel.add(element.getContent());
        }
    }

    /** Keeps the layout label, the Edit dashboard menu and the arranging buttons in step with the mode and the editor. */
    private void updateFreeControls() {
        boolean free = GaugeLayout.isFreeMode(config);
        boolean editing = freeArea.isEditing();
        if (editing && gaugeEdits != null) {
            // arranging renumbers the free gauges' slots
            gaugeEdits.clear();
        }
        layoutModeLabel.setText(free ? "Free layout" : "Grid layout · "
            + config.getIntProperty(GaugeLayout.ROWS, DEFAULT_ROWS) + " × "
            + config.getIntProperty(GaugeLayout.COLUMNS, DEFAULT_COLUMNS));
        gridModeItem.setSelected(!free);
        freeModeItem.setSelected(free);
        gridSizeMenu.setEnabled(!free);
        if (gaugesWindow != null) {
            gaugesWindow.setShrinkEnabled(free);
        }
        addGaugeItem.setEnabled(free);
        editLayoutItem.setEnabled(free && !editing);
        doneEditingButton.setVisible(editing);
        undoButton.setVisible(editing);
        redoButton.setVisible(editing);
        resetArrangeButton.setVisible(editing);
        undoButton.setEnabled(freeArea.canUndo());
        redoButton.setEnabled(freeArea.canRedo());
    }

    /** One submenu per saved template, with Rename… and Delete; refilled each time it opens. */
    void fillTemplatesMenu(JMenu menu) {
        menu.removeAll();
        GaugeTemplates templates = freeArea.getTemplates();
        if (templates.list().isEmpty()) {
            JMenuItem none = new JMenuItem("None saved yet: while arranging, right-click a gauge > Save as template…");
            none.setEnabled(false);
            menu.add(none);
            return;
        }
        for (GaugeTemplates.Template template : templates.list()) {
            JMenu entry = new JMenu(template.getName());
            JMenuItem rename = new JMenuItem("Rename…");
            rename.addActionListener(e -> renameTemplateWithDialog(template));
            entry.add(rename);
            JMenuItem delete = new JMenuItem("Delete");
            delete.addActionListener(e -> {
                if (JOptionPane.showConfirmDialog(this.content, "Delete the template \"" + template.getName()
                    + "\"? Gauges already made from it stay as they are.", "Gauge templates",
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    deleteTemplate(template);
                }
            });
            entry.add(delete);
            menu.add(entry);
        }
    }

    private void renameTemplateWithDialog(GaugeTemplates.Template template) {
        String name = template.getName();
        while (true) {
            name = (String) JOptionPane.showInputDialog(this.content, "New name:", "Rename template",
                JOptionPane.PLAIN_MESSAGE, null, null, name);
            if (name == null) {
                return;
            }
            String problem = GaugeTemplates.checkName(name);
            if (problem == null && !renameTemplate(template, name)) {
                problem = "Another template is called \"" + name.trim() + "\".";
            }
            if (problem == null) {
                return;
            }
            JOptionPane.showMessageDialog(this.content, problem, "Rename template", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** Renames {@code template}, keeping Add gauge's last choice on it; false when the name is taken. */
    boolean renameTemplate(GaugeTemplates.Template template, String newName) {
        String oldName = template.getName();
        if (!freeArea.getTemplates().rename(template, newName)) {
            return false;
        }
        if ((GaugeStylePicker.TEMPLATE + oldName).equals(config.getProperty(GaugeStylePicker.LAST_STYLE, null))) {
            config.setProperty(GaugeStylePicker.LAST_STYLE, GaugeStylePicker.TEMPLATE + newName.trim());
        }
        return true;
    }

    /** Deletes {@code template}; Add gauge goes back to Round if it was the last choice. */
    void deleteTemplate(GaugeTemplates.Template template) {
        if ((GaugeStylePicker.TEMPLATE + template.getName()).equals(config.getProperty(GaugeStylePicker.LAST_STYLE, null))) {
            config.setProperty(GaugeStylePicker.LAST_STYLE, GaugeDisplayKind.ROUND.getKey());
        }
        freeArea.getTemplates().delete(template);
    }

    JMenu getTemplatesMenu() {
        return templatesMenu;
    }

    /**
     * Style row, then the gauge catalog with search; the chosen channel is added to the free layout
     * in the chosen style.
     */
    JPopupMenu createAddGaugeMenu() {
        JPopupMenu menu = new JPopupMenu();
        if (!freeArea.canAddGauge()) {
            JMenuItem full = new JMenuItem("The free layout holds at most " + GaugeLayout.MAX_FREE_GAUGES + " gauges");
            full.setEnabled(false);
            menu.add(full);
            return menu;
        }
        GaugeStylePicker styles = new GaugeStylePicker(config);
        SensorGauge.addGaugeCatalog(uiContext, menu, gaugeName -> {
            GaugeTemplates.Template template = styles.getSelectedTemplate();
            if (template != null) {
                freeArea.addGauge(gaugeName, template);
            } else {
                freeArea.addGauge(gaugeName, styles.getSelected());
            }
        });
        GaugeMenuSearch.addTo(menu);
        menu.insert(styles, 0);
        menu.insert(new JPopupMenu.Separator(), 1);
        return menu;
    }

    // Package-private so tests see the indicator strip under the command bar.
    IndicatorStrip getIndicatorStrip() {
        return indicatorStrip;
    }

    // Package-private so tests drive the free layout and its editor.
    FreeGaugeArea getFreeArea() {
        return freeArea;
    }

    JPanel getFreePanel() {
        return freeArea.getPanel();
    }

    JPopupMenu getEditMenu() {
        return editMenu;
    }

    JMenuItem getEditLayoutItem() {
        return editLayoutItem;
    }

    JMenuItem getAddGaugeItem() {
        return addGaugeItem;
    }

    JMenu getGridSizeMenu() {
        return gridSizeMenu;
    }

    JButton getDoneEditingButton() {
        return doneEditingButton;
    }

    JButton getUndoButton() {
        return undoButton;
    }

    JButton getRedoButton() {
        return redoButton;
    }

    JButton getResetArrangeButton() {
        return resetArrangeButton;
    }

    JLabel getLayoutModeLabel() {
        return layoutModeLabel;
    }

    private List<String> getDefaultLayout() {
        return Arrays.asList(DEFAULT_LAYOUT);
    }

    private void saveConfig(int rows, int columns) {
        config.setProperty(GaugeLayout.ROWS, rows);
        config.setProperty(GaugeLayout.COLUMNS, columns);
    }

    /**
     * Shows the tune's Burn / Discard / Undo / Redo in the toolbar, since settings windows opened here
     * (Ctrl+K) edit the tune. Disabled stand-ins hold the place until the Tuning pane is built, as no
     * tune edit can happen before.
     */
    public void setTuneControls(JComponent controls) {
        tuneControls.removeAll();
        tuneControls.add(controls, BorderLayout.CENTER);
        tuneControls.revalidate();
        tuneControls.repaint();
    }

    /** True while gauges are being arranged, when Ctrl+Z / Ctrl+Y undo the layout, not the tune. */
    public boolean isArrangingGauges() {
        return freeArea.isEditing();
    }

    JComponent getTuneControlsForTests() {
        return tuneControls;
    }

    public JComponent getContent() {
        return dragLayer;
    }

    /**
     * Where a page picked in the settings menu goes: the console opens it in a settings window, as Ctrl+K
     * does. Until this is set, picking a page does nothing.
     */
    public void setSettingsPageOpener(BiConsumer<String, String> pageOpener) {
        this.pageOpener = pageOpener;
    }

    private void openPage(String pageKey, String fieldKey) {
        if (pageKey == null) {
            return;
        }
        openedPage = pageKey;
        // the page opens in its own window; a slid-out menu makes way for it
        autoHideMenu.close();
        if (pageOpener != null) {
            pageOpener.accept(pageKey, fieldKey);
        }
    }

    MainMenuTreeWidget getSettingsMenuForTests() {
        return settingsMenu;
    }

    JSplitPane getMenuSplitForTests() {
        return menuSplit.getSplitPane();
    }

    int getMenuWidthForTests() {
        return menuSplit.getMenuWidth();
    }

    AutoHideMenu getAutoHideMenuForTests() {
        return autoHideMenu;
    }

    StripDragLayer getDragLayerForTests() {
        return (StripDragLayer) dragLayer.getUI();
    }

    /** The panel inside the drag layer: toolbar at the top, gauges in the middle, strips at the edges. */
    JPanel getDockAreaForTests() {
        return content;
    }

    public void setActive(boolean active) {
        this.active = active;
        rpmDemandToken.setActive(active);
        indicatorStrip.setActive(active || uiContext.stripWindows.isHosting(indicatorsHost));
        applyGaugeActivity();
    }

    /** Puts back the gauge of a slot whose settings undo or redo restored. */
    private void rebuildSlot(Node slot) {
        for (GaugesGridElement element : gaugeElements) {
            if (element.shows(slot)) {
                element.rebuild();
            }
        }
        freeArea.rebuildSlot(slot);
    }

    GaugesGridElement getGridElementForTests(int index) {
        return gaugeElements.get(index);
    }

    UndoTimeline.Source getGaugeEditsForTests() {
        return gaugeEdits;
    }

    void setUndoAvailableForTests(boolean available) {
        undoAvailableForTests = available;
    }

    public void destroy() {
        uiContext.undoTimeline.unregister(gaugeEdits);
        autoHideMenu.close();
        dragLayer.removeHierarchyListener(consoleWatcher);
        exitFullScreen();
        if (gaugesWindow != null) {
            // the console is closing: the setting stays, so the window opens again next time
            gaugesWindow.close();
            gaugesWindow = null;
        }
        for (GaugesGridElement element : gaugeElements) {
            element.destroy();
        }
        gaugeElements.clear();
        freeArea.destroy();
        rpmDemandToken.remove();
        uiContext.viewSettings.removeListener(viewListener);
        uiContext.removeConfigImageListener(menuRefresher);
        uiContext.stripWindows.unregister(ViewSettings.Strip.INDICATORS, indicatorsHost);
        indicatorStrip.destroy();
        rpmLabel.destroy();
    }

    public static class DetachedRepository {

        public static final String COUNT = "count";
        public static final String DETACHED = "detached";
        private final UIContext uiContext;
        private List<DetachedSensor> list = new ArrayList<>();
        private Node config;

        public DetachedRepository(UIContext uiContext) {

            this.uiContext = uiContext;
        }

        public void add(DetachedSensor detachedSensor) {
            list.add(detachedSensor);
            saveConfig();
        }

        public void remove(DetachedSensor detachedSensor) {
            list.remove(detachedSensor);
            saveConfig();
        }

        public void load() {
            int count = config.getIntProperty(COUNT, 0);
            for (int i = 0; i < count; i++) {
                DetachedSensor.create(uiContext, config.getChild(DETACHED + i));
            }
        }

        public void saveConfig() {
            config.setProperty(COUNT, list.size());
            int index = 0;
            for (DetachedSensor sensor : list) {
                sensor.saveConfig(config.getChild(DETACHED + index++));
            }
        }

        public void init(Node config) {
            this.config = config;
        }
    }
}
