package com.rusefi.ui;

import javax.swing.*;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The Position and Hide items of a dockable strip. The View menu and each strip's right-click menu use
 * the same items, so both always offer the same edges.
 */
public final class StripMenus {
    public static final String POSITION = "Position";

    private StripMenus() {
    }

    /** A submenu with one radio item per edge; the current edge is ticked whenever the menu opens. */
    public static JMenu createPositionMenu(String text, ViewSettings view, ViewSettings.Strip strip) {
        return createEdgeMenu(text, ViewSettings.Edge.values(), () -> view.getEdge(strip), edge -> view.setEdge(strip, edge));
    }

    /** View > Settings menu: Left or Right of the Tuning tab's work area. */
    public static JMenu createMenuSideMenu(String text, ViewSettings view, ViewSettings.Menu settingsMenu) {
        return createEdgeMenu(text, new ViewSettings.Edge[]{ViewSettings.Edge.LEFT, ViewSettings.Edge.RIGHT},
            () -> view.getMenuSide(settingsMenu), side -> view.setMenuSide(settingsMenu, side));
    }

    private static JMenu createEdgeMenu(String text, ViewSettings.Edge[] edges, Supplier<ViewSettings.Edge> current,
                                        Consumer<ViewSettings.Edge> choose) {
        JMenu menu = new JMenu(text);
        ButtonGroup group = new ButtonGroup();
        for (ViewSettings.Edge edge : edges) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(edge.getLabel());
            item.putClientProperty(ViewSettings.Edge.class, edge);
            item.addActionListener(e -> choose.accept(edge));
            group.add(item);
            menu.add(item);
        }
        selectCurrent(menu, current.get());
        menu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                selectCurrent(menu, current.get());
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        return menu;
    }

    private static void selectCurrent(JMenu menu, ViewSettings.Edge current) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            item.setSelected(item.getClientProperty(ViewSettings.Edge.class) == current);
        }
    }

    /**
     * Appends a separator, Position and Hide to a strip's right-click menu.
     *
     * @param hideText names what is hidden, e.g. "Hide indicators"
     * @param hideTooltip says how to bring it back
     */
    public static void addStripItems(JComponent menu, ViewSettings view, ViewSettings.Strip strip,
                                     String hideText, String hideTooltip, Runnable hide) {
        if (menu.getComponentCount() > 0) {
            menu.add(new JPopupMenu.Separator());
        }
        menu.add(createPositionMenu(POSITION, view, strip));
        JMenuItem hideItem = new JMenuItem(hideText);
        hideItem.setToolTipText(hideTooltip);
        hideItem.addActionListener(e -> hide.run());
        menu.add(hideItem);
    }
}
