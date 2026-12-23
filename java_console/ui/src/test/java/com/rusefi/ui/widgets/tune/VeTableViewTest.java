package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.KeyboardFocusManager;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The VE Autotune table: views, marks and their counts, remembered choices, Both, locks, keyboard and words. The fake
 * source and helpers are shared with {@link VeCellGridLookTest}.
 */
class VeTableViewTest {
    static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    /** Two tables of the synthetic tune; a live session is faked by a fuel change since Start. */
    static final class Fake implements VeTableCells.Source {
        final List<VeAutotune> tunes = new ArrayList<>();
        double[][][] sinceStart;
        boolean live;
        long stamp;

        Fake() throws IniParsingException {
            IniFileModel ini = VeAutotuneTestModel.ini();
            tunes.add(VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(0))));
            tunes.add(VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(1))));
        }

        @Override
        public int count() {
            return tunes.size();
        }

        @Override
        public VeAutotune tune(int table) {
            return tunes.get(table);
        }

        @Override
        public VeCellProposal proposal(int table, int row, int col) {
            return tunes.get(table).proposal(row, col);
        }

        @Override
        public double sinceStart(int table, int row, int col) {
            return sinceStart == null ? Double.NaN : sinceStart[table][row][col];
        }

        @Override
        public boolean live() {
            return live;
        }

        @Override
        public VeLimits limits() {
            return VeOldLimits.LIMITS;
        }

        @Override
        public long stamp() {
            return stamp;
        }

        /** Full data at rpm / kPa with this lambda on both cylinders. */
        void feed(double rpm, double kpa, double lambda) {
            Map<String, Double> frame = frame(METRIC, rpm, kpa, lambda, lambda);
            for (VeAutotune tune : tunes) {
                for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
                    assertTrue(tune.sample(frame, true), () -> "rejected: " + tune.reason);
                }
            }
        }
    }

    static final class Clock {
        long now = 1000;
    }

    static VeTableView view(Fake fake, Node settings, Clock clock) {
        VeTableView view = new VeTableView(settings, () -> { }, () -> clock.now);
        view.setSource(fake);
        return view;
    }

    interface Body {
        void run() throws Throwable;
    }

    static void onEdt(Body body) throws Exception {
        Throwable[] failure = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                body.run();
            } catch (Throwable e) {
                failure[0] = e;
            }
        });
        if (failure[0] instanceof Error) {
            throw (Error) failure[0];
        }
        if (failure[0] != null) {
            throw new IllegalStateException(failure[0]);
        }
    }

    @Test
    void eachViewShowsItsOwnValueInOneUnit() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.02);
            VeTableView view = view(fake, new Node(), new Clock());
            // A preview: the VE Apply would write, the change it would make, and the data.
            assertEquals("52.5", view.textForUnitTest(REAR, VeTableCells.View.VE, 1, 1));
            assertEquals("+5.0", view.textForUnitTest(REAR, VeTableCells.View.CHANGE, 1, 1));
            assertEquals("2.5", view.textForUnitTest(REAR, VeTableCells.View.DATA, 1, 1));
            assertEquals("+2.0", view.textForUnitTest(REAR, VeTableCells.View.CHANGE, 2, 2));
            assertEquals("50.0", view.textForUnitTest(REAR, VeTableCells.View.VE, 3, 4));
            assertEquals("", view.textForUnitTest(REAR, VeTableCells.View.CHANGE, 3, 4), "no change is blank");
            assertEquals("", view.textForUnitTest(REAR, VeTableCells.View.DATA, 3, 4), "no data is blank");
            assertEquals("VE after Apply", view.caption.getText());
            view.setView(VeTableCells.View.CHANGE);
            assertEquals("Fuel change Apply would make, %", view.caption.getText());

            // A live session: the VE in the ECU and the change since Start, always with its sign.
            fake.sinceStart = new double[2][4][5];
            fake.sinceStart[REAR][1][1] = -0.031;
            fake.live = true;
            assertEquals("50.0", view.textForUnitTest(REAR, VeTableCells.View.VE, 1, 1));
            assertEquals("-3.1", view.textForUnitTest(REAR, VeTableCells.View.CHANGE, 1, 1));
            assertEquals("Fuel change since Start, %", view.caption.getText());
            view.setView(VeTableCells.View.VE);
            assertEquals("VE in the ECU now", view.caption.getText());
        });
    }

    @Test
    void changesAreBlueForMoreFuelOrangeForLessAndNeutralWithout() {
        java.awt.Color middle = CalibrationColorPalette.middle();
        assertEquals(middle, VeCellGrid.colour(VeTableCells.View.CHANGE, 0.01, 0, 0));
        assertEquals(VeCellGrid.richer(), VeCellGrid.colour(VeTableCells.View.CHANGE, 12, 0, 0));
        assertEquals(VeCellGrid.leaner(), VeCellGrid.colour(VeTableCells.View.CHANGE, -12, 0, 0));
        assertEquals(VeCellGrid.dataColour(), VeCellGrid.colour(VeTableCells.View.DATA, 9, 0, 0));
        assertEquals(middle, VeCellGrid.colour(VeTableCells.View.DATA, 0, 0, 0));
        assertEquals(CalibrationColorPalette.background(60, 50, 60), VeCellGrid.colour(VeTableCells.View.VE, 60, 50, 60));
        // The text colour of every cell colour contrasts by at least 4.5 : 1.
        for (VeTableCells.View view : VeTableCells.View.values()) {
            for (double value = -20; value <= 20; value += 0.5) {
                java.awt.Color cell = VeCellGrid.colour(view, value, -20, 20);
                assertTrue(contrast(cell, CalibrationColorPalette.foreground(cell)) >= 4.5, view + " " + value);
            }
        }
        assertEquals("+2.0", VeTableCells.changeText(2));
        assertEquals("-0.5", VeTableCells.changeText(-0.5));
        assertEquals("+120", VeTableCells.changeText(120));
    }

    private static double contrast(java.awt.Color a, java.awt.Color b) {
        double x = luminance(a);
        double y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double luminance(java.awt.Color c) {
        return 0.2126 * channel(c.getRed()) + 0.7152 * channel(c.getGreen()) + 0.0722 * channel(c.getBlue());
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    @Test
    void marksAreCountedAndTheLegendShowsOnlyMarksThatExist() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            Clock clock = new Clock();
            VeTableView view = view(fake, new Node(), clock);
            for (JLabel label : view.legend.values()) {
                assertFalse(label.isVisible(), "no mark, no legend");
            }
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            fake.tunes.get(REAR).setLocked(3, 4, true);
            view.cells().invalidate();
            view.refresh();
            VeTableCells cells = view.cells();
            assertTrue(cells.tables[REAR].has(1, 1, VeTableCells.Mark.LIMITED));
            assertFalse(cells.tables[REAR].leaner[1][1], "it wants more fuel");
            assertTrue(cells.tables[REAR].has(2, 2, VeTableCells.Mark.DONE));
            assertTrue(cells.tables[REAR].has(3, 4, VeTableCells.Mark.LOCKED));
            assertEquals(1, cells.count(REAR, VeTableCells.Mark.LIMITED));
            assertEquals(1, cells.count(REAR, VeTableCells.Mark.LOCKED));
            assertEquals(0, cells.count(FRONT, VeTableCells.Mark.LOCKED));
            view.setSize(3000, 1000);
            view.doLayout();
            layout(view);
            view.refresh();
            assertTrue(view.legend.get(VeTableCells.Mark.LOCKED).isVisible());
            assertEquals("Locked 1", view.legend.get(VeTableCells.Mark.LOCKED).getText());
            assertEquals("Limited 2", view.legend.get(VeTableCells.Mark.LIMITED).getText(), "both cylinders shown");
            assertFalse(view.legend.get(VeTableCells.Mark.HELD).isVisible());

            // A live write marks the cell for a short time.
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            view.refresh();
            fake.tunes.get(REAR).ve.values[1][1] = 52.5;
            fake.stamp++;
            view.refresh();
            assertEquals(1, cells.count(REAR, VeTableCells.Mark.WRITTEN));
            assertEquals(1, cells.written(REAR, 1, 1), 1e-9);
            clock.now += VeTableCells.WRITTEN_MILLIS / 2;
            assertEquals(0.5, cells.written(REAR, 1, 1), 1e-9);
            clock.now += VeTableCells.WRITTEN_MILLIS;
            view.refresh();
            assertEquals(0, cells.count(REAR, VeTableCells.Mark.WRITTEN));
        });
    }

    @Test
    void onlyChangedCellsAreTakenAgainAndRepainted() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            Clock clock = new Clock();
            VeTableCells cells = new VeTableCells(fake, () -> clock.now);
            List<int[]> changed = new ArrayList<>();
            cells.refresh((t, r, c) -> changed.add(new int[]{t, r, c}));
            changed.clear();
            cells.refresh((t, r, c) -> changed.add(new int[]{t, r, c}));
            assertTrue(changed.isEmpty(), "nothing changed, nothing repainted");
            fake.feed(2000, 50, 1.1);
            clock.now += VeTableCells.RECOMPUTE_MILLIS;
            cells.refresh((t, r, c) -> changed.add(new int[]{t, r, c}));
            assertFalse(changed.isEmpty());
            for (int[] cell : changed) {
                assertTrue(cell[1] <= 2 && cell[2] <= 2, "only cells around the data: " + cell[1] + "," + cell[2]);
            }
            // Data alone is taken at most every RECOMPUTE_MILLIS.
            fake.feed(3000, 70, 1.05);
            changed.clear();
            cells.refresh((t, r, c) -> changed.add(new int[]{t, r, c}));
            assertTrue(changed.isEmpty());
            clock.now += VeTableCells.RECOMPUTE_MILLIS;
            cells.refresh((t, r, c) -> changed.add(new int[]{t, r, c}));
            assertFalse(changed.isEmpty());
        });
    }

    @Test
    void choicesAreRememberedAndDamagedOnesFallBack() throws Exception {
        onEdt(() -> {
            Node settings = new Node();
            Fake fake = new Fake();
            VeTableView view = view(fake, settings, new Clock());
            assertEquals(VeTableCells.View.VE, view.view());
            view.views.get(VeTableCells.View.DATA).doClick();
            view.cylinders[FRONT].doClick();
            assertEquals("data", settings.getProperty(VeTableView.VIEW_KEY, null));
            assertEquals("1", settings.getProperty(VeTableView.CYLINDERS_KEY, null));
            VeTableView again = view(new Fake(), settings, new Clock());
            assertEquals(VeTableCells.View.DATA, again.view());
            again.setSize(1300, 600);
            layout(again);
            assertEquals(FRONT, again.shown());

            settings.setProperty(VeTableView.VIEW_KEY, "nonsense");
            settings.setProperty(VeTableView.CYLINDERS_KEY, "7");
            VeTableView damaged = view(new Fake(), settings, new Clock());
            assertEquals(VeTableCells.View.VE, damaged.view());
            assertEquals(VeTableView.BOTH, VeTableView.savedCylinders("7"));
            assertEquals(VeTableCells.View.VE, VeTableView.savedView(null));
        });
    }

    @Test
    void bothSitsSideBySideOrStackedOrSaysWhyItCannot() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            assertEquals("Rear", view.cylinders[0].getText());
            assertEquals("Front", view.cylinders[1].getText());
            java.awt.Dimension one = view.grids.get(0).readable();
            int gap = 12;
            area(view, 2 * one.width + gap, one.height);
            assertEquals(-1, view.shown());
            assertTrue(view.sideBySide());
            area(view, one.width, 2 * one.height + gap);
            assertEquals(-1, view.shown());
            assertFalse(view.sideBySide());
            assertTrue(view.cylinders[2].isEnabled());
            area(view, 2 * one.width + gap - 1, 2 * one.height + gap - 1);
            assertEquals(REAR, view.shown(), "the first cylinder while Both cannot fit");
            assertFalse(view.cylinders[2].isEnabled());
            assertTrue(view.cylinders[2].getToolTipText().startsWith("Both tables do not fit readably here"),
                view.cylinders[2].getToolTipText());
            // The choice stays: with room again both come back.
            area(view, 2 * one.width + gap, one.height);
            assertEquals(-1, view.shown());
        });
    }

    /** Lays the tables out in an area of exactly this size. */
    private static void area(VeTableView view, int width, int height) {
        view.area.setSize(width, height);
        layoutOnce(view.area);
    }

    @Test
    void lockedCellsKeepTheirFuelAndLastUntilAnotherEcusTune() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            VeTableView view = view(fake, new Node(), new Clock());
            VeCellGrid rear = view.grids.get(REAR);
            assertFalse(view.lock.isEnabled(), "nothing selected");
            // Shown rows run from the highest load down: stored row 1 is shown row 2.
            rear.table.changeSelection(2, 2, false, false);
            assertTrue(view.lock.isEnabled());
            assertEquals("Lock cells", view.lockButton.getText());
            view.lockButton.doClick();
            assertTrue(fake.tunes.get(REAR).isLocked(1, 1));
            assertFalse(fake.tunes.get(FRONT).isLocked(1, 1));
            assertEquals(VeCellProposal.Status.LOCKED, fake.tunes.get(REAR).proposal(1, 1).status);
            assertEquals(50.0, fake.tunes.get(REAR).proposal(1, 1).newVe, 1e-9);
            assertEquals("Unlock", view.lockButton.getText());
            assertTrue(view.cells().sentence(REAR, 1, 1).contains("until you unlock it, the console "
                + "closes, or until an ECU with another tune or other firmware is connected"));
            // The key L does the same.
            rear.table.getActionMap().get("veLock").actionPerformed(null);
            assertFalse(fake.tunes.get(REAR).isLocked(1, 1));
            assertEquals("veLock", rear.table.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_L, 0)));
            rear.table.getActionMap().get("veLock").actionPerformed(null);

            // New tables of the same tune keep the locks; another ECU's tune drops them.
            Fake same = new Fake();
            view.setSource(same);
            assertTrue(same.tunes.get(REAR).isLocked(1, 1));
            view.forgetLocks();
            Fake other = new Fake();
            view.setSource(other);
            assertFalse(other.tunes.get(REAR).isLocked(1, 1));
        });
    }

    @Test
    void theCellTargetReadsACellsColourAndTextAsTheTableShowsThem() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            VeCellGrid rear = view.grids.get(REAR);
            // Stored row 1 is shown row 2; column 1 is shown column 2 after the load axis.
            java.awt.Component shown = rear.table.prepareRenderer(rear.table.getCellRenderer(2, 2), 2, 2);
            assertEquals(shown.getBackground(), rear.cellColour(1, 1));
            // The model's text: the renderer leaves it out of a column too narrow to show it whole.
            assertEquals(rear.table.getValueAt(2, 2), rear.cellText(1, 1));
        });
    }

    @Test
    void theKeyboardMovesInsideAndTabLeavesAndCellsAreNeverEdited() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            VeCellGrid rear = view.grids.get(REAR);
            assertTrue(rear.table.getFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS)
                .contains(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0)));
            assertTrue(rear.table.getFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS)
                .contains(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK)));
            assertFalse(rear.table.isCellEditable(1, 1));
            rear.table.changeSelection(1, 0, false, false);
            assertEquals(1, rear.table.getSelectedColumn(), "the load column only names the rows");
            assertTrue(rear.table.isFocusable());
        });
    }

    @Test
    void cellsSayInPlainWordsWhatTheyNeedWithoutChannelNames() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            fake.feed(4000, 90, 1.02);
            VeTableView view = view(fake, new Node(), new Clock());
            VeTableCells cells = view.cells();
            assertEquals("Needs about 10 % more fuel, more than one step may change: Apply adds 5 %.",
                cells.sentence(REAR, 1, 1));
            assertEquals("Done: reads within ± 0.5 % AFR error of its target, so it is left alone.",
                cells.sentence(REAR, 2, 2));
            assertEquals("No steady data here yet.", cells.sentence(REAR, 0, 0));
            fake.sinceStart = new double[2][4][5];
            fake.sinceStart[REAR][3][3] = 0.02;
            fake.live = true;
            assertEquals("Needs about 2 % more fuel; the next update adds 2 %; 2 % added so far.",
                cells.sentence(REAR, 3, 3));
            String numbers = cells.numbers(REAR, 1, 1);
            assertTrue(numbers.startsWith("VE 50.0, next update 52.5 (+5.0 % fuel)"), numbers);
            assertTrue(numbers.endsWith("2000 rpm, 50 kPa."), numbers);
            String all = view.grids.get(REAR).describe(2, 2, " ");
            for (String raw : new String[]{"lambdaValue", "Gego", "EGO", "LTFT", "RAM", "deadband", "factor"}) {
                for (int row = 0; row < 4; row++) {
                    for (int col = 0; col < 5; col++) {
                        String text = cells.sentence(REAR, row, col) + " " + cells.numbers(REAR, row, col);
                        assertFalse(text.contains(raw), raw + " in " + text);
                    }
                }
                assertFalse(all.contains(raw));
            }
            for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                assertFalse(VeTableView.markTip(mark).isEmpty());
            }
        });
    }

    @Test
    void theRunningPointFeedsTheFourCellsAroundIt() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            VeTableView view = view(fake, new Node(), new Clock());
            view.setPoints(frame(METRIC, 2500, 60, 1.0, 1.0));
            assertArrayEquals(new int[]{1, 1, 2, 2}, view.grids.get(REAR).fedCells());
            view.setPoints(frame(METRIC, 2000, 50, 1.0, 1.0));
            assertArrayEquals(new int[]{1, 1, 1, 1}, view.grids.get(REAR).fedCells(), "exactly on a cell");
            view.setPoints(java.util.Collections.emptyMap());
            assertNull(view.grids.get(REAR).fedCells());
        });
    }

    @Test
    void theTableFollowsTheRunningPointUnlessScrolledByHand() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            Clock clock = new Clock();
            VeTableView view = view(fake, new Node(), clock);
            view.cylinders[REAR].doClick();
            VeCellGrid grid = view.grids.get(REAR);
            // Room for about one row: the table scrolls.
            view.setSize(900, view.getPreferredSize().height - 3 * grid.minRow);
            layout(view);
            javax.swing.JTable table = grid.table;
            assertTrue(table.getVisibleRect().height < table.getHeight(), "the table scrolls at this size");
            // The lowest load row is at the bottom.
            view.setPoints(frame(METRIC, 2000, 30, 1.0, 1.0));
            java.awt.Rectangle fed = table.getCellRect(table.getRowCount() - 1, 2, true);
            assertTrue(table.getVisibleRect().contains(fed), table.getVisibleRect() + " " + fed);
            view.setPoints(frame(METRIC, 2000, 90, 1.0, 1.0));
            java.awt.Rectangle top = table.getCellRect(0, 2, true);
            assertTrue(table.getVisibleRect().contains(top), table.getVisibleRect() + " " + top);
            // After scrolling by hand the view stays where the operator put it for a while, then follows again.
            grid.handScrolled();
            view.setPoints(frame(METRIC, 2000, 30, 1.0, 1.0));
            assertFalse(table.getVisibleRect().contains(fed), "left where the operator scrolled");
            clock.now += VeCellGrid.HAND_SCROLL_MILLIS;
            view.setPoints(frame(METRIC, 2000, 30, 1.0, 1.0));
            assertTrue(table.getVisibleRect().contains(fed), table.getVisibleRect() + " " + fed);
        });
    }

    @Test
    void aNarrowTableScrollsSidewaysInsteadOfSqueezingItsValues() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.cylinders[REAR].doClick();
            VeCellGrid grid = view.grids.get(REAR);
            javax.swing.JTable table = grid.table;
            view.setSize(grid.readable().width / 2 + 40, 900);
            layout(view);
            assertTrue(table.getWidth() > table.getParent().getWidth(), table.getWidth() + " in "
                + table.getParent().getWidth());
            view.setSize(3000, 900);
            layout(view);
            assertEquals(table.getParent().getWidth(), table.getWidth(), "wide enough: it fills the width");
        });
    }

    @Test
    void scrolledSidewaysAColumnThatIsPartlyCoveredOrCutShowsNoNumber() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.cylinders[REAR].doClick();
            VeCellGrid grid = view.grids.get(REAR);
            javax.swing.JTable table = grid.table;
            view.setSize(grid.readable().width / 2 + 40, 900);
            layout(view);
            javax.swing.JViewport port = (javax.swing.JViewport) table.getParent();
            int axis = table.getColumnModel().getColumn(0).getWidth();
            // Column 2 half under the load axis kept at the left edge.
            java.awt.Rectangle second = table.getCellRect(0, 2, true);
            port.setViewPosition(new java.awt.Point(second.x - axis + second.width / 2, 0));
            assertFalse(grid.shownWhole(2));
            assertEquals(" ", headerText(table, 2));
            assertEquals("", cellText(table, 2));
            assertTrue(grid.shownWhole(3));
            assertEquals(table.getColumnName(3), headerText(table, 3));
            assertFalse(cellText(table, 3).isEmpty());
            int last = table.columnAtPoint(new java.awt.Point(port.getViewPosition().x + port.getWidth() - 1, 0));
            java.awt.Rectangle edge = table.getCellRect(0, last, true);
            boolean cut = edge.x + edge.width > port.getViewPosition().x + port.getWidth() + 1;
            assertEquals(!cut, grid.shownWhole(last), "the column at the right edge shows a number only when whole");
            if (cut) {
                assertEquals(" ", headerText(table, last));
            }
            port.setViewPosition(new java.awt.Point(0, 0));
            assertTrue(grid.shownWhole(1), "unscrolled, the first column sits right of the axis");
            assertEquals(table.getColumnName(1), headerText(table, 1));
        });
    }

    private static String headerText(javax.swing.JTable table, int column) {
        javax.swing.table.TableColumn shown = table.getColumnModel().getColumn(column);
        return ((JLabel) shown.getHeaderRenderer().getTableCellRendererComponent(table, shown.getHeaderValue(), false,
            false, -1, column)).getText();
    }

    private static String cellText(javax.swing.JTable table, int column) {
        return ((JLabel) table.prepareRenderer(table.getCellRenderer(0, column), 0, column)).getText();
    }

    @Test
    void theVeViewSaysItShowsTheEcusVeUntilAPreviewProposesAChange() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            VeTableView view = view(fake, new Node(), new Clock());
            view.setView(VeTableCells.View.VE);
            assertEquals("VE in the ECU now", view.caption.getText(), "nothing collected yet");
            fake.feed(2000, 50, 1.1);
            view.cells().invalidate();
            view.refresh();
            assertEquals("VE after Apply", view.caption.getText());
            fake.sinceStart = new double[2][4][5];
            view.cells().invalidate();
            view.refresh();
            assertEquals("VE in the ECU now", view.caption.getText());
        });
    }

    @Test
    void choicesThatCanBeClickedReadClearlyAndOnlyDisabledOnesAreFaint() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.setSize(1300, 900);
            layout(view);
            java.awt.Color text = javax.swing.UIManager.getColor("Label.foreground");
            for (javax.swing.JToggleButton choice : new javax.swing.JToggleButton[]{view.cylinders[0], view.cylinders[1],
                view.views.get(VeTableCells.View.CHANGE), view.views.get(VeTableCells.View.DATA)}) {
                if (!choice.isSelected()) {
                    assertEquals(text, choice.getForeground(), choice.getText());
                }
            }
            view.views.get(VeTableCells.View.DATA).doClick();
            assertEquals(text, view.views.get(VeTableCells.View.VE).getForeground(), "unchosen again: readable");
            javax.swing.SwingUtilities.updateComponentTreeUI(view);
            assertEquals(text, view.views.get(VeTableCells.View.VE).getForeground(), "after a theme change too");
        });
    }

    /** Twice, as Swing would after a resize: the wrapping toolbar takes its height from its last width. */
    static void layout(java.awt.Component c) {
        layoutOnce(c);
        layoutOnce(c);
    }

    private static void layoutOnce(java.awt.Component c) {
        c.doLayout();
        if (c instanceof java.awt.Container) {
            for (java.awt.Component child : ((java.awt.Container) c).getComponents()) {
                layoutOnce(child);
            }
        }
    }
}
