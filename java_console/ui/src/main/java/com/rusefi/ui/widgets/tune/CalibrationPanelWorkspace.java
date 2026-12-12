package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.GroupMenuModel;
import com.opensr5.ini.MenuItem;
import com.opensr5.ini.MenuModel;
import com.opensr5.ini.PanelModel;
import com.opensr5.ini.SubMenuModel;
import com.opensr5.ini.TableModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns the main calibration view and the persisted, modeless copies of selected pages. */
public final class CalibrationPanelWorkspace {
    public static final String CONFIG_KEY = "detached_panels";
    private final UIContext uiContext;
    private final Node config;
    private final Node tableOrientationConfig;
    private final CalibrationDialogWidget primary;
    private final JScrollPane primaryScroll;
    private final Map<CalibrationPanelKey, DetachedPanel> panels = new LinkedHashMap<>();
    private final WindowFactory windowFactory;
    private final Supplier<List<Rectangle>> screens;
    private Consumer<ConfigurationImage> onConfigChange = image -> { };
    private Runnable undoBoundary = () -> { };
    /** [tag:tune_undo_keys] Gives each page window the tune's Ctrl+Z / Ctrl+Y. */
    private Consumer<JComponent> undoKeys = host -> { };
    private Supplier<ConfigurationImage> burnedImage = () -> null;
    private Supplier<ConfigurationImage> ramImage = () -> null;
    private PinoutLink onShowInPinout = value -> { };
    /** Passes show and preview on to whichever link is set when the button is used. */
    private final PinoutLink pinoutLink = PinoutLink.forwarding(() -> onShowInPinout);
    private BiFunction<String, String, SubMenuModel> settingPageFinder = (field, from) -> null;
    /** Asks whichever finder is set when a page is built or a link is used. */
    private final SettingsSummaryLine.SettingOpener settingOpener = new SettingsSummaryLine.SettingOpener() {
        @Override
        public String pageName(String fieldKey, String fromPageKey) {
            SubMenuModel page = settingPageFinder.apply(fieldKey, fromPageKey);
            return page == null ? null : page.getName();
        }

        @Override
        public void open(String fieldKey, String fromPageKey) {
            SubMenuModel page = settingPageFinder.apply(fieldKey, fromPageKey);
            if (page != null) {
                openPanel(page.getKey(), fieldKey);
            }
        }
    };
    private IniFileModel ini;
    private ConfigurationImage image;
    private String primaryKey;
    private byte[] detachedImageContent;
    private Window owner;
    private boolean restoring;
    private boolean synchronizing;
    private boolean destroyed;
    private final WindowAdapter ownerListener = new WindowAdapter() {
        @Override
        public void windowOpened(WindowEvent event) {
            restoreWindows();
        }
    };

    public CalibrationPanelWorkspace(UIContext uiContext, Node config) {
        this(uiContext, config, null);
    }

    public CalibrationPanelWorkspace(UIContext uiContext, Node config, Node tableOrientationConfig) {
        this(uiContext, config, tableOrientationConfig, SwingPanelWindow::new,
            CalibrationPanelWorkspace::usableScreens);
    }

    // Window factory keeps persistence and edit synchronization testable without a display.
    CalibrationPanelWorkspace(UIContext uiContext, Node config, WindowFactory windowFactory,
                              Supplier<List<Rectangle>> screens) {
        this(uiContext, config, null, windowFactory, screens);
    }

    CalibrationPanelWorkspace(UIContext uiContext, Node config, Node tableOrientationConfig,
                              WindowFactory windowFactory, Supplier<List<Rectangle>> screens) {
        this.uiContext = uiContext;
        this.config = config == null ? new Node() : config;
        this.tableOrientationConfig = tableOrientationConfig == null ? new Node() : tableOrientationConfig;
        this.windowFactory = windowFactory;
        this.screens = screens;
        primary = new CalibrationDialogWidget(uiContext, this.tableOrientationConfig);
        primaryScroll = new JScrollPane(primary.getViewportPane());
        primary.setDetachAction(this::detachCurrentPanel);
        // [tag:page_title_bar] detached windows show the name in their own title bar
        primary.setPageTitles(CalibrationPanelWorkspace::panelTitle);
        primary.setOnViewChanged(this::primaryViewChanged);
        primary.setOnTableOrientationChange(() -> orientationChanged(primary));
        primary.setOnConfigChange(changed -> edited(primary, changed));
        primary.setOnUndoBoundary(() -> undoBoundary.run());
        primary.setOnShowInPinout(pinoutLink);
        primary.setSettingOpener(settingOpener);
        for (int i = 0; i < this.config.getIntProperty("count", 0); i++) {
            Node saved = this.config.getChild("panel" + i);
            String key = saved.getProperty("key");
            if (!key.isEmpty()) {
                CalibrationPanelKey panelKey = new CalibrationPanelKey(key, saved.getBoolProperty("ownContent"));
                panels.put(panelKey, new DetachedPanel(panelKey, new Rectangle(
                    saved.getIntProperty("x", 80), saved.getIntProperty("y", 80),
                    saved.getIntProperty("width", 800), saved.getIntProperty("height", 600))));
            }
        }
        primaryScroll.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0
                    && primaryScroll.isShowing()) {
                restore(SwingUtilities.getWindowAncestor(primaryScroll));
            }
        });
    }

    public CalibrationDialogWidget getPrimary() {
        return primary;
    }

    public JComponent getContent() {
        return primaryScroll;
    }

    public void setOnConfigChange(Consumer<ConfigurationImage> listener) {
        onConfigChange = listener;
    }

    /** [tag:undo_boundary] Ends the current undo step, for the main page and every detached panel. */
    /** [tag:tune_undo_keys] Installs the tune's undo keys on the content of each page window opened from now on. */
    public void setUndoKeys(Consumer<JComponent> undoKeys) {
        this.undoKeys = undoKeys == null ? host -> { } : undoKeys;
    }

    public void setOnUndoBoundary(Runnable undoBoundary) {
        this.undoBoundary = undoBoundary == null ? () -> { } : undoBoundary;
    }

    /** [tag:unburned_marks] The last burned tune, for the main page and every detached panel. */
    public void setBurnedImage(Supplier<ConfigurationImage> burned) {
        burnedImage = burned;
        primary.setBurnedImage(burned);
        for (DetachedPanel panel : panels.values()) {
            if (panel.widget != null) {
                panel.widget.setBurnedImage(burned);
            }
        }
    }

    /** [tag:ram_write_mode] What ECU RAM holds in Manual write mode, for the main page and every detached panel. */
    public void setRamImage(Supplier<ConfigurationImage> ram) {
        ramImage = ram;
        primary.setRamImage(ram);
        for (DetachedPanel panel : panels.values()) {
            if (panel.widget != null) {
                panel.widget.setRamImage(ram);
            }
        }
    }

    /** Re-marks the main page and every detached panel, e.g. after a burn. */
    public void refreshUnburnedMarks() {
        primary.refreshUnburnedMarks();
        for (DetachedPanel panel : panels.values()) {
            if (panel.widget != null) {
                panel.widget.refreshUnburnedMarks();
            }
        }
    }

    public void setOnShowInPinout(PinoutLink listener) {
        onShowInPinout = listener;
    }

    /**
     * [tag:settings_summary_line] Finds the menu page, other than the one given, where a setting is
     * edited; a setting named in a page's summary line opens that page in a window, marked.
     */
    public void setSettingPageFinder(BiFunction<String, String, SubMenuModel> finder) {
        settingPageFinder = finder == null ? (field, from) -> null : finder;
    }

    /** Can be called before the owner opens, including when the Tuning tab is not selected. */
    public void restore(Window owner) {
        if (destroyed) {
            return;
        }
        if (this.owner != owner) {
            if (this.owner != null) {
                this.owner.removeWindowListener(ownerListener);
            }
            this.owner = owner;
            if (owner != null) {
                owner.addWindowListener(ownerListener);
            }
        }
        if (owner != null && owner.isShowing()) {
            restoreWindows();
        }
    }

    void restoreWindows() {
        if (destroyed) {
            return;
        }
        restoring = true;
        refreshDetached(null);
    }

    private void primaryViewChanged() {
        if (synchronizing || destroyed) {
            return;
        }
        IniFileModel currentIni = primary.getCurrentIniFileModel();
        ConfigurationImage currentImage = primary.getWorkingImage();
        String currentKey = primary.getCurrentKey();
        boolean onlyNavigated = !Objects.equals(primaryKey, currentKey)
            && ini == currentIni && hasSameContent(detachedImageContent, currentImage);
        ini = currentIni;
        image = currentImage;
        primaryKey = currentKey;
        detachedImageContent = copyContent(currentImage);
        primary.setDetachAvailable(image != null && new CalibrationPanelKey(primary.getCurrentKey()).isSupported(ini));
        if (!onlyNavigated) {
            refreshDetached(null);
        }
    }

    /** [tag:detached_calibration_sync] Every view edits a clone. Publish to all peers before
     * notifying the session/toolbar, so a subsequent edit or burn cannot use an older image.
     * The source stays intact to preserve its text caret and table/curve drag state.
     * Primary replacements (undo, discard, load/reconnect) use the same fan-out; navigation
     * only fans out when it also changes image contents or the INI model.
     */
    private void edited(CalibrationDialogWidget source, ConfigurationImage changed) {
        if (synchronizing || destroyed) {
            return;
        }
        image = changed;
        detachedImageContent = copyContent(changed);
        synchronizing = true;
        try {
            if (source != primary) {
                refresh(primary, primaryScroll, new CalibrationPanelKey(primary.getCurrentKey()));
            }
            refreshDetached(source);
        } finally {
            synchronizing = false;
        }
        onConfigChange.accept(changed);
    }

    private void orientationChanged(CalibrationDialogWidget source) {
        SwingUtilities.invokeLater(() -> {
            if (destroyed || image == null) {
                return;
            }
            synchronizing = true;
            try {
                if (source != primary && primary.getCurrentKey() != null) {
                    refresh(primary, primaryScroll, new CalibrationPanelKey(primary.getCurrentKey()));
                }
                refreshDetached(source);
            } finally {
                synchronizing = false;
            }
            fitWindowsToContent(source);
        });
    }

    /**
     * [tag:table_window_fit] A detached window is no taller than its content, so it does not hide the
     * gauges behind empty space. The table's 3D preview is the only content that stretches to fill
     * the height it is given; while it is on, windows keep their size, except that the window where it
     * was switched on grows enough to show it. With it off, every window shrinks to its content.
     */
    private void fitWindowsToContent(CalibrationDialogWidget source) {
        boolean preview = previewOn();
        for (DetachedPanel panel : panels.values()) {
            if (panel.window == null) {
                continue;
            }
            if (!preview) {
                panel.window.fitHeight(false);
            } else if (panel.widget == source) {
                panel.window.fitHeight(true);
            }
        }
    }

    private boolean previewOn() {
        return tableOrientationConfig.getBoolProperty(TuningTableView.PREVIEW_PROPERTY);
    }

    /**
     * The window height for content wanting {@code wanted} px: shorter when the window is taller,
     * longer only when {@code grow} is set, and never past the screen.
     */
    static Rectangle fitHeight(Rectangle bounds, int wanted, boolean grow, List<Rectangle> screens) {
        if (wanted >= bounds.height && !grow) {
            return bounds;
        }
        Rectangle fitted = new Rectangle(bounds);
        fitted.height = wanted;
        return fitBounds(fitted, screens);
    }

    /**
     * Rebuilds the open dialog and every detached panel at the same scroll position, keeping edits;
     * for display choices that rows read when built ("Descriptions" on the Tuning toolbar).
     */
    public void rebuildViews() {
        if (destroyed || image == null) {
            return;
        }
        synchronizing = true;
        try {
            if (primary.getCurrentKey() != null) {
                refresh(primary, primaryScroll, new CalibrationPanelKey(primary.getCurrentKey()));
            }
            refreshDetached(null);
        } finally {
            synchronizing = false;
        }
    }

    private static byte[] copyContent(ConfigurationImage image) {
        return image == null ? null : image.getContent().clone();
    }

    private static boolean hasSameContent(byte[] content, ConfigurationImage image) {
        return content == null ? image == null : image != null && Arrays.equals(content, image.getContent());
    }

    public void detachCurrentPanel() {
        CalibrationPanelKey key = new CalibrationPanelKey(primary.getCurrentKey());
        if (destroyed || image == null || !key.isSupported(ini)) {
            return;
        }
        DetachedPanel panel = panels.get(key);
        if (panel == null) {
            // A fresh window packs its own form. Only restored windows have saved outer bounds.
            panel = new DetachedPanel(key, null);
            panels.put(key, panel);
        }
        restoring = true;
        refreshDetached(null);
        panel.window.toFront();
        saveLayout();
    }

    /**
     * Opens a menu page in its own window from any tab, centred on the console, or brings the page's
     * window to the front when it is already open.
     *
     * @return false while there is no tune to show or the loaded INI has no such page
     */
    public boolean openPanel(String key) {
        return openPanel(key, null);
    }

    /**
     * {@link #openPanel(String)}, then marks the row of setting {@code fieldKey} in the window, as a search
     * result for that setting asks; a null field marks nothing.
     */
    public boolean openPanel(String key, String fieldKey) {
        if (!openPanelWindow(key)) {
            return false;
        }
        if (fieldKey != null) {
            DetachedPanel panel = panels.get(new CalibrationPanelKey(key));
            CalibrationDialogWidget widget = panel.widget;
            // the rows are laid out on the next event
            SwingUtilities.invokeLater(() -> {
                if (panel.widget == widget && widget != null) {
                    widget.highlightField(fieldKey);
                }
            });
        }
        return true;
    }

    private boolean openPanelWindow(String key) {
        CalibrationPanelKey panelKey = new CalibrationPanelKey(key);
        if (destroyed || image == null || !panelKey.isSupported(ini)) {
            return false;
        }
        DetachedPanel panel = panels.get(panelKey);
        if (panel == null) {
            panel = new DetachedPanel(panelKey, null);
            panels.put(panelKey, panel);
        }
        if (panel.window == null) {
            Rectangle screen = owner == null ? screens.get().get(0) : screenForBounds(owner.getBounds(), screens.get());
            openPanel(panel, null, screen);
        }
        // the windows of other pages saved earlier open too, as after a detach
        restoring = true;
        refreshDetached(null);
        panel.window.toFront();
        saveLayout();
        return true;
    }

    private void refreshDetached(CalibrationDialogWidget source) {
        for (DetachedPanel panel : panels.values()) {
            if (image == null || !panel.key.isSupported(ini)) {
                panel.dispose();
                continue;
            }
            if (panel.window == null && restoring) {
                List<Rectangle> availableScreens = screens.get();
                Rectangle screen = owner == null ? availableScreens.get(0)
                    : screenForBounds(owner.getBounds(), availableScreens);
                openPanel(panel, new Point(screen.x + 40, screen.y + 40), screen);
            } else if (panel.widget != null && panel.widget != source) {
                refresh(panel.widget, panel.scroll, panel.key);
            }
            if (panel.window != null) {
                panel.window.setCanSplit(!panel.key.splitParts(ini).isEmpty());
            }
        }
    }

    /** @param position where a fresh window goes, or null to centre it on the owner */
    private void openPanel(DetachedPanel panel, Point position, Rectangle screen) {
        panel.widget = new CalibrationDialogWidget(uiContext, tableOrientationConfig);
        panel.scroll = new JScrollPane(panel.widget.getViewportPane());
        // its own window, out of reach of the Tuning toolbar's keys
        undoKeys.accept(panel.scroll);
        panel.widget.setOnConfigChange(changed -> edited(panel.widget, changed));
        panel.widget.setOnUndoBoundary(() -> undoBoundary.run());
        CalibrationDialogWidget widget = panel.widget;
        panel.widget.setOnTableOrientationChange(() -> orientationChanged(widget));
        panel.widget.setOnShowInPinout(pinoutLink);
        panel.widget.setSettingOpener(settingOpener);
        panel.widget.setBurnedImage(burnedImage);
        panel.widget.setRamImage(ramImage);
        refresh(panel.widget, panel.scroll, panel.key);
        panel.window = windowFactory.create(owner, title(panel.key), panel.scroll,
            () -> closePanel(panel.key), () -> splitPanel(panel.key), !panel.key.splitParts(ini).isEmpty(), bounds -> {
                panel.bounds = new Rectangle(bounds);
                saveLayout();
            });
        boolean fresh = panel.bounds == null;
        if (fresh) {
            panel.bounds = panel.window.getBounds();
            panel.bounds.setLocation(position != null ? position
                : centred(owner == null ? screen : owner.getBounds(), panel.bounds.getSize()));
        }
        panel.bounds = fitBounds(panel.bounds, fresh ? Collections.singletonList(screen) : screens.get());
        panel.window.setBounds(panel.bounds);
        panel.widget.setActive(true);
        panel.window.show(fresh);
        if (!fresh && !previewOn()) {
            // [tag:table_window_fit] A fresh window is packed; a restored one keeps its saved size
            // unless that is taller than its content.
            panel.window.fitHeight(false);
        }
    }

    private String title(CalibrationPanelKey key) {
        return panelTitle(ini, key.name) + (key.ownContent ? " — General" : "");
    }

    /** The name a page goes by: its window title, and the title in its header line. */
    static String panelTitle(IniFileModel ini, String key) {
        if (ini.getDialogs().containsKey(key)) {
            String title = namedTitle(ini, key);
            if (title != null) {
                return title;
            }
            // Anonymous layout groups still need a useful window title after splitting.
            for (DialogModel parent : ini.getDialogs().values()) {
                String parentTitle = namedTitle(ini, parent.getKey());
                if (parentTitle == null) {
                    continue;
                }
                for (PanelModel panel : parent.getPanels()) {
                    if (key.equals(panel.getPanelName())) {
                        return parentTitle + " — " + placementLabel(panel.getPlacement());
                    }
                }
            }
            return "Settings";
        }
        TableModel table = TablePages.find(ini, key);
        return table != null ? table.getTitle() : ini.getCurves().get(key).getTitle();
    }

    /**
     * A dialog's own title, or else the label of the menu entry that opens it: layout dialogs such as
     * {@code triggerConfiguration} are declared with an empty title and named only by their menu entry.
     */
    private static String namedTitle(IniFileModel ini, String dialogKey) {
        DialogModel dialog = ini.getDialogs().get(dialogKey);
        String title = dialog == null ? null : dialog.getUiName();
        if (title != null && !title.trim().isEmpty()) {
            return title;
        }
        for (MenuModel menu : ini.getMenus()) {
            String label = menuLabel(menu.getItems(), dialogKey);
            if (label != null) {
                return label;
            }
        }
        return null;
    }

    private static String menuLabel(List<MenuItem> items, String key) {
        for (MenuItem item : items) {
            if (item instanceof SubMenuModel && key.equals(((SubMenuModel) item).getKey())) {
                String name = ((SubMenuModel) item).getName();
                if (name != null && !name.trim().isEmpty()) {
                    return name;
                }
            } else if (item instanceof GroupMenuModel) {
                String nested = menuLabel(((GroupMenuModel) item).getItems(), key);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static String placementLabel(String placement) {
        if ("west".equalsIgnoreCase(placement)) {
            return "Left";
        }
        if ("east".equalsIgnoreCase(placement)) {
            return "Right";
        }
        if ("north".equalsIgnoreCase(placement)) {
            return "Top";
        }
        if ("south".equalsIgnoreCase(placement)) {
            return "Bottom";
        }
        return "Settings";
    }

    private void refresh(CalibrationDialogWidget widget, JScrollPane scroll, CalibrationPanelKey key) {
        Point position = scroll.getViewport().getViewPosition();
        if (key.ownContent) {
            widget.update(key.ownDialog(ini), ini, image);
        } else {
            widget.update(key.name, ini, image);
        }
        scroll.getViewport().setViewPosition(position);
    }

    private void splitPanel(CalibrationPanelKey key) {
        DetachedPanel parent = panels.get(key);
        List<CalibrationPanelKey> parts = key.splitParts(ini);
        if (destroyed || parent == null || parent.window == null || parts.isEmpty()
                || !commitEditors(parent.scroll)) {
            return;
        }
        Rectangle origin = parent.window.getBounds();
        int offset = 0;
        for (CalibrationPanelKey part : parts) {
            DetachedPanel child = panels.get(part);
            if (child == null) {
                child = new DetachedPanel(part, null);
                panels.put(part, child);
            }
            if (child.window == null) {
                Rectangle screen = screenForBounds(origin, screens.get());
                openPanel(child, new Point(origin.x + offset, origin.y + offset), screen);
            }
            child.window.toFront();
            offset += 32;
        }
        // Commit editors and create all replacement views before disposing the original.
        closePanel(key);
    }

    private static boolean commitEditors(Component component) {
        if (component instanceof JTable) {
            JTable table = (JTable) component;
            if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
                return false;
            }
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (!commitEditors(child)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void closePanel(CalibrationPanelKey key) {
        DetachedPanel panel = panels.remove(key);
        if (panel != null) {
            panel.dispose();
            saveLayout();
        }
    }

    private void saveLayout() {
        config.getConfig().clear();
        config.setProperty("count", panels.size());
        int index = 0;
        for (DetachedPanel panel : panels.values()) {
            if (panel.window != null) {
                panel.bounds = panel.window.getBounds();
            }
            Node saved = config.getChild("panel" + index++);
            saved.setProperty("key", panel.key.name);
            saved.setProperty("ownContent", panel.key.ownContent);
            saved.setProperty("x", panel.bounds.x);
            saved.setProperty("y", panel.bounds.y);
            saved.setProperty("width", panel.bounds.width);
            saved.setProperty("height", panel.bounds.height);
        }
    }

    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        saveLayout();
        if (owner != null) {
            owner.removeWindowListener(ownerListener);
        }
        for (DetachedPanel panel : panels.values()) {
            panel.dispose();
        }
        primary.destroy();
    }

    static Rectangle fitBounds(Rectangle bounds, List<Rectangle> screens) {
        Rectangle screen = screenForBounds(bounds, screens);
        int width = Math.min(screen.width, Math.max(1, bounds.width));
        int height = Math.min(screen.height, Math.max(1, bounds.height));
        return new Rectangle(Math.max(screen.x, Math.min(bounds.x, screen.x + screen.width - width)),
            Math.max(screen.y, Math.min(bounds.y, screen.y + screen.height - height)), width, height);
    }

    private static Point centred(Rectangle area, Dimension size) {
        return new Point(area.x + (area.width - size.width) / 2, area.y + (area.height - size.height) / 2);
    }

    private static Rectangle screenForBounds(Rectangle bounds, List<Rectangle> screens) {
        Rectangle screen = screens.get(0);
        long bestArea = 0;
        for (Rectangle candidate : screens) {
            Rectangle intersection = bounds.intersection(candidate);
            long area = intersection.isEmpty() ? 0 : (long) intersection.width * intersection.height;
            if (area > bestArea) {
                bestArea = area;
                screen = candidate;
            }
        }
        return screen;
    }

    private static List<Rectangle> usableScreens() {
        List<Rectangle> screens = new ArrayList<>();
        for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            GraphicsConfiguration configuration = device.getDefaultConfiguration();
            Rectangle bounds = new Rectangle(configuration.getBounds());
            Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
            bounds.x += insets.left;
            bounds.y += insets.top;
            bounds.width -= insets.left + insets.right;
            bounds.height -= insets.top + insets.bottom;
            screens.add(bounds);
        }
        return screens;
    }

    private final class DetachedPanel {
        final CalibrationPanelKey key;
        Rectangle bounds;
        CalibrationDialogWidget widget;
        JScrollPane scroll;
        PanelWindow window;

        DetachedPanel(CalibrationPanelKey key, Rectangle bounds) {
            this.key = key;
            this.bounds = bounds;
        }

        void dispose() {
            if (window != null) {
                bounds = window.getBounds();
                widget.setOnConfigChange(null);
                window.dispose();
                window = null;
                widget.destroy();
                widget = null;
            }
        }
    }

    interface PanelWindow {
        void show(boolean packToContent);
        void toFront();
        Rectangle getBounds();
        void setBounds(Rectangle bounds);
        void setCanSplit(boolean canSplit);
        /** Shortens the window to its content's height, or with {@code grow} also lengthens it. */
        void fitHeight(boolean grow);
        void dispose();
    }

    interface WindowFactory {
        PanelWindow create(Window owner, String title, JScrollPane content,
                           Runnable close, Runnable split, boolean canSplit, Consumer<Rectangle> moved);
    }

    private static final class SwingPanelWindow implements PanelWindow {
        private final JDialog dialog;
        private final Consumer<Boolean> setCanSplit;
        private boolean disposed;

        SwingPanelWindow(Window owner, String title, JScrollPane content,
                         Runnable close, Runnable split, boolean canSplit, Consumer<Rectangle> moved) {
            dialog = new JDialog(owner, title, Dialog.ModalityType.MODELESS);
            dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            setCanSplit = DetachedPanelTitleBar.install(dialog, split, canSplit);
            dialog.add(content);
            dialog.pack();
            dialog.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    close.run();
                }
            });
            dialog.addComponentListener(new ComponentAdapter() {
                private void saveBounds() {
                    if (!disposed) {
                        moved.accept(dialog.getBounds());
                    }
                }

                @Override
                public void componentMoved(ComponentEvent event) {
                    saveBounds();
                }

                @Override
                public void componentResized(ComponentEvent event) {
                    saveBounds();
                }
            });
        }

        @Override
        public void show(boolean packToContent) {
            if (packToContent) {
                dialog.addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowOpened(WindowEvent event) {
                        // Native decoration insets can change when the window manager maps the dialog.
                        // Repack only fresh windows; restored windows keep the user's saved bounds.
                        dialog.pack();
                        dialog.setBounds(fitBounds(dialog.getBounds(), usableScreens()));
                        dialog.removeWindowListener(this);
                    }
                });
            }
            dialog.setVisible(true);
        }

        @Override
        public void toFront() {
            dialog.toFront();
        }

        @Override
        public Rectangle getBounds() {
            return dialog.getBounds();
        }

        @Override
        public void setBounds(Rectangle bounds) {
            dialog.setBounds(bounds);
        }

        @Override
        public void setCanSplit(boolean canSplit) {
            setCanSplit.accept(canSplit);
        }

        @Override
        public void fitHeight(boolean grow) {
            if (disposed) {
                return;
            }
            // Wrapped toolbars and rows report their height for the width they were laid out at.
            dialog.validate();
            Rectangle bounds = dialog.getBounds();
            Rectangle fitted = CalibrationPanelWorkspace.fitHeight(bounds,
                dialog.getPreferredSize().height, grow, usableScreens());
            if (!fitted.equals(bounds)) {
                dialog.setBounds(fitted);
            }
        }

        @Override
        public void dispose() {
            disposed = true;
            dialog.dispose();
        }
    }
}
