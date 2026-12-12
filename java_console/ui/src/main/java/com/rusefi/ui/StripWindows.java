package com.rusefi.ui;

import com.rusefi.ui.widgets.tune.IndicatorStripSettings;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.*;
import java.util.List;

/**
 * [tag:strip_window] Opens a window for each detached strip. Every tab that shows a strip registers its
 * copy as a {@link Host}; while the strip is detached one copy moves into the window (the Gauges and
 * Tuning tabs share one indicator window) and keeps polling whichever tab is open. Docking it again, from
 * the window's title bar or a menu, hands the copy back to its tab.
 */
public class StripWindows {
    /** A tab's copy of a strip. */
    public interface Host {
        JComponent getStripContent();

        /** The copy moved into the window or back: the tab decides again whether it polls. */
        void hostingChanged();

        /** Lays the strip out for a window this wide, inside its borders. */
        default void fitWindow(int width) {
        }

        /**
         * The strip fills the window's height too, so resizing the window resizes its parts (the gauge cards);
         * otherwise it keeps its own height at the top and scrolls when longer (the indicator chips).
         */
        default boolean fillsWindowHeight() {
            return false;
        }

        /** The tab's drag layer: dragging the window's title bar over it docks the strip at its edges. */
        StripDragLayer getDropTarget();
    }

    static final Dimension INDICATORS_SIZE = new Dimension(520, 180);
    static final Dimension GAUGES_SIZE = new Dimension(220, 480);

    private final ViewSettings view;
    private final IndicatorStripSettings indicatorSettings;
    private final Map<ViewSettings.Strip, List<Host>> hosts = new EnumMap<>(ViewSettings.Strip.class);
    private final Map<ViewSettings.Strip, Host> hosting = new EnumMap<>(ViewSettings.Strip.class);
    private final Map<ViewSettings.Strip, FloatingStripWindow> windows = new EnumMap<>(ViewSettings.Strip.class);
    /** Console windows whose opening re-checks the strips, so a strip detached at start-up opens with them. */
    private final Set<Window> watchedOwners = Collections.newSetFromMap(new WeakHashMap<>());
    private final HierarchyListener hierarchyListener = e -> update();

    public StripWindows(ViewSettings view, IndicatorStripSettings indicatorSettings) {
        this.view = view;
        this.indicatorSettings = indicatorSettings;
        view.addListener(this::update);
        indicatorSettings.addListener(this::update);
    }

    public void register(ViewSettings.Strip strip, Host host) {
        hosts.computeIfAbsent(strip, s -> new ArrayList<>()).add(host);
        if (host.getDropTarget() != null) {
            // the tab is built before it joins the console window: wait for that window
            host.getDropTarget().getLayer().addHierarchyListener(hierarchyListener);
        }
        update();
    }

    public void unregister(ViewSettings.Strip strip, Host host) {
        List<Host> list = hosts.get(strip);
        if (list != null) {
            list.remove(host);
        }
        if (host.getDropTarget() != null) {
            host.getDropTarget().getLayer().removeHierarchyListener(hierarchyListener);
        }
        if (hosting.get(strip) == host) {
            hosting.remove(strip);
            closeWindow(strip);
        }
        update();
    }

    /** Whether {@code host}'s copy is the one in the strip's window, so it polls while its tab is hidden. */
    public boolean isHosting(Host host) {
        return hosting.containsValue(host);
    }

    public boolean isShown(ViewSettings.Strip strip) {
        return strip == ViewSettings.Strip.INDICATORS ? indicatorSettings.isStripVisible()
            : view.isShown(ViewSettings.Part.TUNING_GAUGES);
    }

    /** Hides the strip; View > Indicators or View > Tuning Gauges shows it again. */
    void hide(ViewSettings.Strip strip) {
        if (strip == ViewSettings.Strip.INDICATORS) {
            indicatorSettings.setStripVisible(false);
        } else {
            view.setShown(ViewSettings.Part.TUNING_GAUGES, false);
        }
    }

    /** Detaches the strip into a window whose top-left corner is near {@code screenPoint}. */
    void detachAt(ViewSettings.Strip strip, Point screenPoint) {
        Rectangle stored = view.getWindowBounds(strip);
        Dimension size = stored != null ? stored.getSize() : defaultSize(strip);
        view.setWindowBounds(strip, new Rectangle(screenPoint.x - 20, screenPoint.y - 10, size.width, size.height));
        view.setEdge(strip, ViewSettings.Edge.FLOATING);
    }

    static Dimension defaultSize(ViewSettings.Strip strip) {
        return new Dimension(strip == ViewSettings.Strip.INDICATORS ? INDICATORS_SIZE : GAUGES_SIZE);
    }

    /** While the window's title bar is dragged: lights up the edge under the pointer, in a showing tab. */
    ViewSettings.Edge previewDock(ViewSettings.Strip strip, Point screenPoint) {
        ViewSettings.Edge found = null;
        for (Host host : hostsOf(strip)) {
            StripDragLayer target = host.getDropTarget();
            ViewSettings.Edge edge = target == null ? null : target.previewFromOutside(strip, screenPoint);
            if (edge != null) {
                found = edge;
            }
        }
        return found;
    }

    void endPreview(ViewSettings.Strip strip) {
        for (Host host : hostsOf(strip)) {
            if (host.getDropTarget() != null) {
                host.getDropTarget().endPreviewFromOutside();
            }
        }
    }

    private List<Host> hostsOf(ViewSettings.Strip strip) {
        return new ArrayList<>(hosts.getOrDefault(strip, new ArrayList<>()));
    }

    /** Opens, refills or closes each strip's window to match the settings. */
    private void update() {
        for (ViewSettings.Strip strip : ViewSettings.Strip.values()) {
            List<Host> list = hosts.getOrDefault(strip, new ArrayList<>());
            Window owner = ownerOf(list);
            boolean wanted = view.getEdge(strip) == ViewSettings.Edge.FLOATING && isShown(strip) && !list.isEmpty()
                && !GraphicsEnvironment.isHeadless() && ownerReady(list, owner);
            Host old = hosting.get(strip);
            if (!wanted) {
                hosting.remove(strip);
                closeWindow(strip);
                if (old != null) {
                    old.hostingChanged();
                }
                continue;
            }
            Host host = old != null && list.contains(old) ? old : list.get(0);
            hosting.put(strip, host);
            FloatingStripWindow window = windows.get(strip);
            if (window == null) {
                window = new FloatingStripWindow(this, view, strip, owner);
                windows.put(strip, window);
            }
            window.show(host);
            if (old != host) {
                if (old != null) {
                    old.hostingChanged();
                }
                host.hostingChanged();
            }
        }
    }

    private void closeWindow(ViewSettings.Strip strip) {
        FloatingStripWindow window = windows.remove(strip);
        if (window != null) {
            window.close();
        }
    }

    /**
     * A strip window opens over the console window, once that is on screen; a tab not yet in a window
     * waits. A copy without a drop target has no window to wait for.
     */
    private boolean ownerReady(List<Host> list, Window owner) {
        if (owner != null) {
            if (!owner.isShowing() && watchedOwners.add(owner)) {
                owner.addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowOpened(WindowEvent e) {
                        update();
                    }
                });
            }
            return owner.isShowing();
        }
        for (Host host : list) {
            if (host.getDropTarget() != null) {
                return false;
            }
        }
        return true;
    }

    private static Window ownerOf(List<Host> list) {
        for (Host host : list) {
            if (host.getDropTarget() != null) {
                Window window = SwingUtilities.getWindowAncestor(host.getDropTarget().getLayer());
                if (window != null) {
                    return window;
                }
            }
        }
        return null;
    }

    FloatingStripWindow getWindowForTests(ViewSettings.Strip strip) {
        return windows.get(strip);
    }
}
