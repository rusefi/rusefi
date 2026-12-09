package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.beans.XMLDecoder;
import java.beans.XMLEncoder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_sizes] A page opens with the divider positions it was left with. */
class PanelSizesTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;

    @Test
    void draggedSizesComeBackAfterARestart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            Component panel = find(widget.getContentPane(), "Settings");
            int natural = panel.getWidth();
            find(widget.getContentPane(), PanelDivider.class).moveBy(120);
            layout(scroll, WIDTH, HEIGHT);
            // the table beside it gives up to 120 pixels: how many depends on the font it is drawn with
            int dragged = panel.getWidth();
            assertTrue(dragged > natural && dragged <= natural + 120, natural + " -> " + dragged);

            CalibrationDialogWidget reopened = page(roundTrip(settings), "xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(reopened.getViewportPane()), WIDTH, HEIGHT);
            assertEquals(dragged, find(reopened.getContentPane(), "Settings").getWidth());
        });
    }

    @Test
    void stackedTablesKeepTheirShares() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, null, "curve1", null, "curve2", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            divider.moveBy(-100);
            layout(scroll, WIDTH, HEIGHT);
            Container column = divider.getParent();
            int first = column.getComponent(0).getHeight();
            int second = column.getComponent(2).getHeight();

            CalibrationDialogWidget reopened = page(settings, null, "curve1", null, "curve2", null);
            layout(new JScrollPane(reopened.getViewportPane()), WIDTH, HEIGHT);
            Container reopenedColumn = find(reopened.getContentPane(), PanelDivider.class).getParent();
            assertEquals(first, reopenedColumn.getComponent(0).getHeight());
            assertEquals(second, reopenedColumn.getComponent(2).getHeight());
        });
    }

    @Test
    void openingAnotherPageInTheSameWindowRestoresEach() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            int natural = find(widget.getContentPane(), "Settings").getWidth();
            find(widget.getContentPane(), PanelDivider.class).moveBy(80);

            widget.update("table1", ini(), image());
            widget.update(dialog("xAxis", "settings", null, "table1", null), ini(), image());
            layout(scroll, WIDTH, HEIGHT);
            assertEquals(natural + 80, find(widget.getContentPane(), "Settings").getWidth());
        });
    }

    @Test
    void aPageOfAnotherShapeOpensWithNaturalSizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            find(widget.getContentPane(), PanelDivider.class).moveBy(120);

            // the same page id after an INI update that put a curve where the settings were
            CalibrationDialogWidget changed = page(settings, "xAxis", "curve1", null, "table1", null);
            layout(new JScrollPane(changed.getViewportPane()), WIDTH, HEIGHT);
            assertFalse(PanelSizes.isCustomized(changed.getContentPane()));
        });
    }

    @Test
    void resetLayoutForgetsThePage() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Component panel = find(widget.getContentPane(), "Settings");
            int natural = panel.getWidth();
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            divider.moveBy(120);
            Node page = settings.getChild(PanelSizes.NODE).getChild("page");
            assertNotNull(page.getProperty(PanelSizes.SIZES, null));

            JPopupMenu menu = divider.menu();
            JMenuItem reset = (JMenuItem) menu.getComponent(0);
            assertEquals("Reset layout", reset.getText());
            reset.doClick();

            assertNull(page.getProperty(PanelSizes.SIZES, null), "nothing is kept for a page at its natural sizes");
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            assertEquals(natural, panel.getWidth());
        });
    }

    @Test
    void doubleClickResetIsRemembered() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            divider.moveBy(120);
            divider.reset();
            assertNull(settings.getChild(PanelSizes.NODE).getChild("page").getProperty(PanelSizes.SIZES, null));
        });
    }

    @Test
    void damagedSavedSizesAreIgnored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            Node page = settings.getChild(PanelSizes.NODE).getChild("page");
            page.setProperty(PanelSizes.LAYOUT, PanelSizes.signature(widget.getContentPane()));
            page.setProperty(PanelSizes.SIZES, "sx,-");

            CalibrationDialogWidget reopened = page(settings, "xAxis", "settings", null, "table1", null);
            assertFalse(PanelSizes.isCustomized(reopened.getContentPane()));
        });
    }

    @Test
    void signatureNamesRowsColumnsAndWhatGrows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("R:fg", PanelSizes.signature(
                page("xAxis", "settings", null, "table1", null).getContentPane()));
            assertEquals("C:gg", PanelSizes.signature(
                page(null, "curve1", null, "curve2", null).getContentPane()));
            assertEquals("", PanelSizes.signature(
                new CalibrationDialogWidget(new UIContext()).getContentPane()));
        });
    }

    static Node roundTrip(Node node) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (XMLEncoder encoder = new XMLEncoder(bytes)) {
            encoder.writeObject(node);
        }
        try (XMLDecoder decoder = new XMLDecoder(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (Node) decoder.readObject();
        }
    }
}
