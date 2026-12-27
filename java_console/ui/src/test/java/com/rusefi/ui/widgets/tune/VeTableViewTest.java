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
        /** Per table: the live session does not write it. */
        final boolean[] notChosen = new boolean[2];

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
        public boolean notChosen(int table) {
            return notChosen[table];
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

    /** [tag:ve_cell_need] */
    @Test
    void theToDoViewKeepsOneLookPerCell() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            VeTableView view = view(fake, new Node(), new Clock());
            assertEquals("+10.0", view.textForUnitTest(REAR, VeTableCells.View.TODO, 1, 1));
            assertEquals(view.textForUnitTest(REAR, VeTableCells.View.ERROR, 1, 1),
                view.textForUnitTest(REAR, VeTableCells.View.TODO, 1, 1), "the AFR error view's number");
            assertEquals("0.0", view.textForUnitTest(REAR, VeTableCells.View.ERROR, 2, 2));
            assertEquals("", view.textForUnitTest(REAR, VeTableCells.View.TODO, 2, 2), "done: the sign says it");
            assertEquals("", view.textForUnitTest(REAR, VeTableCells.View.TODO, 3, 4), "no data");
            VeTableCells cells = view.cells();
            VeTableCells.Table rear = cells.tables[REAR];
            assertEquals(VeCellNeed.Look.STILL_OFF, rear.need[1][1].look);
            assertEquals(VeCellNeed.Look.DONE, rear.need[2][2].look);
            assertSame(VeCellNeed.NONE, rear.need[3][4]);
            assertEquals(rear.error[1][1], rear.value(VeTableCells.View.TODO, 1, 1), 0);
            assertTrue(Double.isNaN(rear.value(VeTableCells.View.TODO, 2, 2)), "a number for Still off only");
            int all = 0;
            for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
                all += cells.count(REAR, look);
            }
            assertEquals(4 * 5, all, "every cell has one look");
            assertEquals(1, cells.count(REAR, VeCellNeed.Look.STILL_OFF));
            assertEquals(1, cells.count(REAR, VeCellNeed.Look.DONE));
            assertEquals(18, cells.count(REAR, VeCellNeed.Look.NO_DATA));
        });
    }

    @Test
    void theToDoViewIsRemembered() throws Exception {
        onEdt(() -> {
            Node settings = new Node();
            VeTableView view = view(new Fake(), settings, new Clock());
            assertEquals("To do", view.views.get(VeTableCells.View.TODO).getText());
            view.views.get(VeTableCells.View.TODO).doClick();
            assertEquals("todo", settings.getProperty(VeTableView.VIEW_KEY, null));
            assertEquals("AFR error, % (+ = lean)", view.caption.getText(), "the only numbers in this view");
            assertNull(view.views.get(VeTableCells.View.TODO).getToolTipText());
            assertEquals(VeTableCells.View.TODO, view(new Fake(), settings, new Clock()).view());
            settings.setProperty(VeTableView.VIEW_KEY, "nonsense");
            assertEquals(VeTableCells.View.VE, view(new Fake(), settings, new Clock()).view());
        });
    }

    /** A cell's tooltip in the AFR error view, then in the To do view, both freshly taken. */
    private static String[] tooltips(VeTableView view, Fake fake, int row, int col) {
        String[] texts = new String[2];
        VeTableCells.View[] shown = {VeTableCells.View.ERROR, VeTableCells.View.TODO};
        for (int i = 0; i < 2; i++) {
            view.setView(shown[i]);
            fake.stamp++;
            view.refresh();
            texts[i] = view.grids.get(REAR).describe(4 - 1 - row, col + 1, "\n");
        }
        return texts;
    }

    /** [tag:ve_cell_need] */
    @Test
    void theTooltipOfATableNotChosenNamesNoUpdate() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            fake.feed(4000, 90, 1.02);
            fake.feed(2000, 50, 1.1);
            fake.tunes.get(REAR).sample(frame(METRIC, 5000, 30, 1.1, 1.1), true);
            fake.tunes.get(REAR).sample(frame(METRIC, 5000, 30, 1.1, 1.1), true);
            VeTableView view = view(fake, new Node(), new Clock());
            int[][] cells = {{3, 3}, {1, 1}, {0, 4}};
            VeCellProposal.Status[] statuses = {VeCellProposal.Status.UPDATED, VeCellProposal.Status.LIMITED,
                VeCellProposal.Status.LOW_DATA};
            String[] places = {"4000 rpm, 90 kPa.", "2000 rpm, 50 kPa.", "5000 rpm, 30 kPa."};
            String[] today = new String[3];
            for (int i = 0; i < 3; i++) {
                assertEquals(statuses[i], fake.proposal(REAR, cells[i][0], cells[i][1]).status);
                String[] texts = tooltips(view, fake, cells[i][0], cells[i][1]);
                assertEquals(texts[0], texts[1], "a table being tuned has today's tooltip");
                assertTrue(texts[0].endsWith("; " + places[i]), texts[0]);
                today[i] = texts[0];
            }
            assertTrue(today[0].contains("update"), today[0]);
            fake.notChosen[REAR] = true;
            for (int i = 0; i < 3; i++) {
                String[] texts = tooltips(view, fake, cells[i][0], cells[i][1]);
                assertEquals("This table is not tuned in this session.\n" + places[i], texts[1]);
                assertFalse(texts[1].contains("update") || texts[1].contains("Needs"), texts[1]);
                assertEquals(today[i], texts[0], "the AFR error view keeps its text");
            }
            assertEquals("Load 90 kPa", view.grids.get(REAR).describe(0, 0, "\n"), "the load axis");
        });
    }

    @Test
    void theTooltipOfATableNotLearnedLeadsWithItsReason() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            VeTableView view = view(fake, new Node(), new Clock());
            VeAutotune rear = fake.tunes.get(REAR);
            rear.unitsMismatch = true;
            assertNotNull(rear.stopMessage());
            String[] texts = tooltips(view, fake, 1, 1);
            assertFalse(texts[0].startsWith(rear.stopMessage()), texts[0]);
            assertEquals(rear.stopMessage() + " " + texts[0], texts[1]);
        });
    }

    @Test
    void theCellBoxOfTheToDoViewIsTheAfrErrorViews() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            VeTableView view = view(fake, new Node(), new Clock());
            VeCellGrid grid = view.grids.get(REAR);
            double[][] points = {{3000, 70}, {2000, 50}, {5000, 90}};
            String[] values = {"0.0", "+10.0", "-"};
            VeCellNeed.Look[] looks = {VeCellNeed.Look.DONE, VeCellNeed.Look.STILL_OFF, VeCellNeed.Look.NO_DATA};
            for (int i = 0; i < 3; i++) {
                grid.clearSteadyPoint();
                grid.steadyPoint(100 * i, points[i][0], points[i][1]);
                view.setView(VeTableCells.View.ERROR);
                VeCellTarget.Target error = VeCockpit.targetOf(grid, fake, "Rear");
                view.setView(VeTableCells.View.TODO);
                VeCellTarget.Target toDo = VeCockpit.targetOf(grid, fake, "Rear");
                assertEquals(looks[i], view.cells().tables[REAR].need[error.aim.row()][error.aim.column()].look);
                assertEquals(values[i], toDo.value);
                assertEquals(error.value, toDo.value);
                assertEquals(error.fill, toDo.fill, values[i]);
                assertEquals(error.status, toDo.status);
                assertEquals(error.statusLevel, toDo.statusLevel);
                assertEquals(error.detail, toDo.detail);
            }
        });
    }

    private static final String[] LOOKS = {"Done", "Still off", "Ride more", "No data yet", "Cannot be tuned now"};

    /** The look labels' texts in the legend's order. */
    private static List<String> looks(VeTableView view) {
        List<String> texts = new ArrayList<>();
        for (java.awt.Component label : view.legendPanel.getComponents()) {
            if (view.needLegend.containsValue(label)) {
                assertTrue(label.isVisible(), ((JLabel) label).getText());
                texts.add(((JLabel) label).getText());
            }
        }
        return texts;
    }

    private static List<String> counted(int... counts) {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < LOOKS.length; i++) {
            texts.add(LOOKS[i] + " " + counts[i]);
        }
        return texts;
    }

    /** [tag:ve_cell_need] */
    @Test
    void theToDoLegendNamesAndCountsTheFiveLooks() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            VeTableView view = view(fake, new Node(), new Clock());
            view.setSize(3000, 1000);
            layout(view);
            assertEquals(-1, view.shown());
            view.views.get(VeTableCells.View.TODO).doClick();
            assertEquals(counted(0, 0, 0, 40, 0), looks(view), "all five, also at 0; both tables shown");
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            fake.tunes.get(REAR).setLocked(3, 4, true);
            view.cells().invalidate();
            view.refresh();
            assertEquals(counted(2, 2, 0, 35, 1), looks(view));
            assertFalse(view.legend.get(VeTableCells.Mark.DONE).isVisible(), "Done stands once");
            assertTrue(view.legend.get(VeTableCells.Mark.LOCKED).isVisible(), "the other marks stay");
            assertFalse(view.changeKey.isVisible());
            List<java.awt.Component> order = java.util.Arrays.asList(view.legendPanel.getComponents());
            for (JLabel look : view.needLegend.values()) {
                assertNotNull(look.getIcon(), look.getText());
                assertEquals(view.legend.get(VeTableCells.Mark.LOCKED).getIcon().getIconWidth(),
                    look.getIcon().getIconWidth());
                for (JLabel mark : view.legend.values()) {
                    assertTrue(order.indexOf(look) < order.indexOf(mark), look.getText() + " before " + mark.getText());
                }
            }
            for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
                assertEquals(look == VeCellNeed.Look.CANNOT ? "Locked, in the lugging corner with no data, at its "
                    + "session limit, or its table is not being tuned." : null,
                    view.needLegend.get(look).getToolTipText(), look.label);
            }
            view.cylinders[REAR].doClick();
            layout(view);
            view.refresh();
            assertEquals(counted(1, 1, 0, 17, 1), looks(view), "Rear alone");
            view.cylinders[FRONT].doClick();
            layout(view);
            view.refresh();
            assertEquals(counted(1, 1, 0, 18, 0), looks(view), "Front alone");
            for (VeTableCells.View other : VeTableCells.View.values()) {
                view.setView(other);
                for (JLabel label : view.needLegend.values()) {
                    assertEquals(other == VeTableCells.View.TODO, label.isVisible(), other + " " + label.getText());
                }
                assertEquals(other != VeTableCells.View.TODO, view.legend.get(VeTableCells.Mark.DONE).isVisible(),
                    other + ": the mark's own Done");
            }
            assertEquals(VeTableCells.View.TODO, view.view());
            view.setSource(null);
            for (JLabel label : view.needLegend.values()) {
                assertFalse(label.isVisible(), "no tables, no legend");
            }
        });
    }

    @Test
    void theToDoButtonNeedsNoRoomOfItsOwn() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            int button = view.views.get(VeTableCells.View.TODO).getPreferredSize().width;
            assertTrue(button > 20);
            assertEquals(view.choices.getPreferredSize().width - button, view.choicesWidth());
            int width = view.choicesWidth() + view.widestLegendForUnitTest();
            view.setSize(width, 900);
            layout(view);
            assertEquals(0, view.legendPanel.getY(), "one row");
            view.setSize(width - 1, 900);
            layout(view);
            assertTrue(view.legendPanel.getY() > 0, "two rows");
        });
    }

    /** Every part of the choices row but the caption, whole and inside it. */
    private static void assertButtonsWhole(VeTableView view) {
        int right = 0;
        for (java.awt.Component part : view.choices.getComponents()) {
            if (part == view.caption || !part.isVisible()) {
                continue;
            }
            assertEquals(part.getPreferredSize(), part.getSize(), "keeps its size");
            assertTrue(part.getX() >= right && part.getX() + part.getWidth() <= view.choices.getWidth(),
                part.getBounds() + " in " + view.choices.getWidth());
            assertTrue(part.getY() >= 0 && part.getY() + part.getHeight() <= view.choices.getHeight(),
                part.getBounds() + " in " + view.choices.getHeight());
            right = part.getX() + part.getWidth();
        }
        assertTrue(view.lockButton.isVisible());
    }

    @Test
    void onlyTheCaptionGivesWay() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.setView(VeTableCells.View.DATA);
            java.awt.Dimension size = view.choices.getPreferredSize();
            view.choices.setSize(size.width, size.height);
            layout(view.choices);
            int caption = view.caption.getPreferredSize().width;
            assertEquals(caption, view.caption.getWidth(), "with room enough whole");
            assertButtonsWhole(view);
            view.choices.setSize(size.width - 40, size.height);
            layout(view.choices);
            assertEquals(caption - 40, view.caption.getWidth());
            assertButtonsWhole(view);
        });
    }

    /** Every mark shown with a three-digit count, as a large table in use can have it. */
    private static void fillLegend(VeTableView view) {
        for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
            JLabel label = view.legend.get(mark);
            label.setText(mark.label + " 384");
            label.setVisible(true);
        }
        view.changedLegend.setText(VeTableView.CHANGED + " 384");
        view.changedLegend.setVisible(true);
    }

    private static void assertWhole(JLabel label, java.awt.Container row, int height) {
        assertTrue(label.getX() >= 0 && label.getX() + label.getWidth() <= row.getWidth() && label.getY() >= 0
            && label.getY() + label.getHeight() <= height && label.getWidth() == label.getPreferredSize().width,
            label.getText() + " " + label.getBounds() + " in " + row.getWidth() + " x " + height);
    }

    @Test
    void theButtonPushesNoMarkOutOfTheRow() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.setView(VeTableCells.View.CHANGE);
            int width = view.choicesWidth() + view.widestLegendForUnitTest();
            view.setSize(width, 900);
            layout(view);
            fillLegend(view);
            layout(view);
            assertEquals(0, view.legendPanel.getY(), "one row");
            assertWhole(view.changeKey, view.legendPanel, view.legendPanel.getHeight());
            assertWhole(view.legend.get(VeTableCells.Mark.WRITTEN), view.legendPanel, view.legendPanel.getHeight());
            int button = view.views.get(VeTableCells.View.TODO).getPreferredSize().width;
            int missing = view.caption.getPreferredSize().width - view.caption.getWidth();
            assertTrue(missing > 0 && missing <= button, "the caption gives the button's width: " + missing);
            assertButtonsWhole(view);
        });
    }

    @Test
    void theFiveLooksStayInTheLegendRow() throws Exception {
        VeCellGridLookTest.withTheme(false, () -> {
            Fake fake;
            try {
                fake = new Fake();
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
            VeTableView view = view(fake, new Node(), new Clock());
            view.setView(VeTableCells.View.TODO);
            view.setSize(939, 900);
            layout(view);
            fillLegend(view);
            for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
                view.needLegend.get(look).setText(look.label + " 384");
            }
            layout(view);
            assertTrue(view.legendPanel.getY() > 0, "a row of its own");
            for (JLabel look : view.needLegend.values()) {
                assertWhole(look, view.legendPanel, view.legendPanel.getHeight());
            }
        });
    }

    @Test
    void aStopMessageThatStartsHatchesTheTableAtTheNextRefresh() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            Clock clock = new Clock();
            VeTableCells cells = new VeTableCells(fake, () -> clock.now);
            cells.refresh((t, r, c) -> { });
            assertSame(VeCellNeed.NONE, cells.tables[REAR].need[1][1]);
            VeAutotune rear = fake.tunes.get(REAR);
            int updates = rear.updates;
            rear.unitsMismatch = true;
            assertEquals(updates, rear.updates, "nothing else says that something changed");
            cells.refresh((t, r, c) -> { });
            assertEquals(VeCellNeed.Why.TABLE_NOT_LEARNED, cells.tables[REAR].need[1][1].why);
            assertSame(VeCellNeed.NONE, cells.tables[FRONT].need[1][1], "the other table can learn");
            rear.unitsMismatch = false;
            cells.refresh((t, r, c) -> { });
            assertSame(VeCellNeed.NONE, cells.tables[REAR].need[1][1], "and back");
        });
    }

    @Test
    void aLookThatChangesRepaintsItsCell() throws Exception {
        onEdt(() -> {
            Fake fake = new Fake();
            Clock clock = new Clock();
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            fake.feed(4000, 90, 1.02);
            VeTableCells cells = new VeTableCells(fake, () -> clock.now);
            cells.refresh((t, r, c) -> { });
            VeTableCells.Table rear = cells.tables[REAR];
            assertEquals(VeCellProposal.Status.UPDATED, fake.proposal(REAR, 3, 3).status);
            assertEquals(VeCellNeed.Look.STILL_OFF, rear.need[3][3].look);
            String before = rear.marks[3][3] + " " + rear.fill[3][3] + " " + rear.builds[3][3] + " " + rear.error[3][3]
                + " " + rear.ve[3][3];
            List<String> changed = new ArrayList<>();
            fake.notChosen[REAR] = true;
            fake.stamp++;
            cells.refresh((t, r, c) -> changed.add(t + "/" + r + "/" + c));
            assertEquals(VeCellNeed.Why.TABLE_NOT_CHOSEN, rear.need[3][3].why);
            assertEquals(before, rear.marks[3][3] + " " + rear.fill[3][3] + " " + rear.builds[3][3] + " "
                + rear.error[3][3] + " " + rear.ve[3][3], "nothing else of the cell changed");
            assertEquals("", rear.text(VeTableCells.View.TODO, 3, 3));
            assertTrue(changed.contains("0/3/3"), changed.toString());
            assertFalse(changed.contains("1/3/3"), "the other table is written");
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
    /** These cells, stored {row, col}, per table. */
    private static List<List<int[]>> cellsOf(int[][] rear, int[][] front) {
        List<List<int[]>> cells = new ArrayList<>();
        cells.add(java.util.Arrays.asList(rear));
        cells.add(java.util.Arrays.asList(front));
        return cells;
    }

    private static String outlined(VeTableView view, int table) {
        StringBuilder text = new StringBuilder();
        for (int[] cell : view.grids.get(table).outlined()) {
            text.append(cell[0]).append('/').append(cell[1]).append(' ');
        }
        return text.toString().trim();
    }

    /** [tag:ve_result_card] Show on the result card: outlines, never a selection. */
    @Test
    void showCellsKeepsBothAndSelectsNothing() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.setSize(3000, 1000);
            view.cylinders[2].doClick();
            layout(view);
            assertEquals(-1, view.shown());
            view.showCells(cellsOf(new int[][]{{1, 1}, {2, 3}}, new int[][]{{0, 4}}));
            layout(view);
            view.showOutlined();
            assertEquals(-1, view.shown());
            assertTrue(view.views.get(VeTableCells.View.TODO).isSelected());
            assertEquals("1/1 2/3", outlined(view, REAR));
            assertEquals("0/4", outlined(view, FRONT));
            assertTrue(view.grids.get(REAR).selectedCells().isEmpty());
            assertTrue(view.grids.get(FRONT).selectedCells().isEmpty());
            assertFalse(view.lock.isEnabled());
            view.showCells(cellsOf(new int[0][], new int[][]{{3, 3}}));
            layout(view);
            assertEquals(-1, view.shown(), "Both stays");
            assertEquals("", outlined(view, REAR));
            assertEquals("3/3", outlined(view, FRONT));
            view.clearOutline();
            assertEquals("", outlined(view, FRONT));
        });
    }

    /** [tag:ve_result_card] */
    @Test
    void showCellsSwitchesOnlyWhenTheShownTableHasNone() throws Exception {
        onEdt(() -> {
            Node settings = new Node();
            VeTableView view = view(new Fake(), settings, new Clock());
            int[][] some = {{1, 1}};
            int[][] none = new int[0][];
            view.setSize(3000, 1000);
            view.cylinders[REAR].doClick();
            layout(view);
            view.showCells(cellsOf(some, some));
            layout(view);
            assertEquals(REAR, view.shown());
            view.showCells(cellsOf(none, none));
            layout(view);
            assertEquals(REAR, view.shown());
            view.showCells(cellsOf(none, some));
            layout(view);
            assertEquals(FRONT, view.shown());
            assertEquals("" + FRONT, settings.getProperty(VeTableView.CYLINDERS_KEY));

            view.cylinders[2].doClick();
            view.setSize(view.readableWidth() + 20, view.heightFor(4) + 20);
            layout(view);
            assertEquals(REAR, view.shown(), "both do not fit");
            view.showCells(cellsOf(none, some));
            layout(view);
            assertEquals(FRONT, view.shown());
            assertEquals(VeTableView.BOTH, settings.getProperty(VeTableView.CYLINDERS_KEY));
            view.showCells(cellsOf(some, none));
            layout(view);
            assertEquals(REAR, view.shown());
            view.showCells(cellsOf(none, some));
            view.setSize(3000, 1000);
            layout(view);
            assertEquals(-1, view.shown(), "with room again both show");
        });
    }

    /** [tag:ve_result_card] */
    @Test
    void showCellsScrollsOnlyWhenNoneIsInView() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            VeCellGrid grid = view.grids.get(REAR);
            view.cylinders[REAR].doClick();
            layout(view);
            // Room for two of the four loads and about three of the five speeds.
            view.setSize(view.readableWidth() - 2 * grid.minColumn, view.heightFor(2));
            layout(view);
            layout(view);
            javax.swing.JTable table = grid.table;
            int axis = table.getColumnModel().getColumn(0).getWidth();
            java.awt.Rectangle first = table.getVisibleRect();
            assertTrue(first.width < table.getWidth() && first.height < table.getHeight(), first + " " + table.getSize());
            assertEquals(new java.awt.Point(), first.getLocation());

            view.showCells(cellsOf(new int[][]{{0, 4}, {3, 0}}, new int[0][]));
            layout(view);
            view.showOutlined();
            assertEquals(first, table.getVisibleRect(), "3/0 is in view");

            view.showCells(cellsOf(new int[][]{{0, 4}, {0, 0}}, new int[0][]));
            layout(view);
            assertEquals(first, table.getVisibleRect(), "not before the tables are laid out");
            view.showOutlined();
            java.awt.Rectangle scrolled = table.getVisibleRect();
            assertTrue(scrolled.contains(table.getCellRect(3, 5, true)), "the first one: " + scrolled);

            // A column that the load axis covers is not in view.
            int covered = table.columnAtPoint(new java.awt.Point(scrolled.x + axis / 2, scrolled.y + 1)) - 1;
            assertTrue(covered >= 0, "" + covered);
            view.showCells(cellsOf(new int[][]{{0, covered}}, new int[0][]));
            layout(view);
            view.showOutlined();
            assertTrue(table.getCellRect(3, covered + 1, true).x >= table.getVisibleRect().x + axis,
                table.getVisibleRect().toString());
        });
    }

    /** [tag:ve_result_card] A scroll by Show counts as one by hand: the running point does not take the view back at once. */
    @Test
    void theRunningPointWaitsAfterShowScrolled() throws Exception {
        onEdt(() -> {
            Clock clock = new Clock();
            VeTableView view = view(new Fake(), new Node(), clock);
            VeCellGrid grid = view.grids.get(REAR);
            view.cylinders[REAR].doClick();
            layout(view);
            view.setSize(view.readableWidth() - 2 * grid.minColumn, view.heightFor(2));
            layout(view);
            layout(view);
            // The engine runs at 3/0, at the other corner of the table.
            java.awt.Rectangle running = grid.table.getCellRect(0, 1, true);
            view.setPoints(frame(METRIC, 1000, 90, 1.0, 1.0));
            assertTrue(grid.table.getVisibleRect().contains(running), grid.table.getVisibleRect().toString());
            view.showCells(cellsOf(new int[][]{{0, 4}}, new int[0][]));
            layout(view);
            view.showOutlined();
            java.awt.Rectangle scrolled = grid.table.getVisibleRect();
            assertTrue(scrolled.contains(grid.table.getCellRect(3, 5, true)), scrolled.toString());
            assertFalse(scrolled.contains(running), scrolled.toString());
            clock.now += VeCellGrid.HAND_SCROLL_MILLIS - 1;
            view.setPoints(frame(METRIC, 1010, 89, 1.0, 1.0));
            assertEquals(scrolled, grid.table.getVisibleRect(), "stays at the outlined cell");
            clock.now++;
            view.setPoints(frame(METRIC, 1000, 90, 1.0, 1.0));
            assertTrue(grid.table.getVisibleRect().contains(running), "follows again");
        });
    }

    /** [tag:ve_result_card] Show had switched to the front table, then a tune with one VE table comes. */
    @Test
    void anotherTuneStartsAtItsFirstTable() throws Exception {
        onEdt(() -> {
            VeTableView view = view(new Fake(), new Node(), new Clock());
            view.cylinders[2].doClick();
            view.setSize(view.readableWidth() + 20, view.heightFor(4) + 20);
            layout(view);
            view.showCells(cellsOf(new int[0][], new int[][]{{1, 1}}));
            layout(view);
            assertEquals(FRONT, view.shown());
            Fake one = new Fake();
            one.tunes.remove(FRONT);
            view.setSource(one);
            layout(view);
            assertEquals(REAR, view.shown());
        });
    }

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
