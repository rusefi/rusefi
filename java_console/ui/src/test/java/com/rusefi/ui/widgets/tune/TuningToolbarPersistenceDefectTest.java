package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.FlatClientProperties;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileModelMocks;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.field.ScalarIniField;
import com.opensr5.ini.field.StringIniField;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.FieldType;
import com.rusefi.io.LinkManager;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.TuningPane;
import org.junit.jupiter.api.Test;

import com.rusefi.ui.basic.LoadTuneHelper;
import javax.swing.*;
import java.awt.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TuningToolbarPersistenceDefectTest {
    private static final int LUA_PAGE = 0x0400;

    @Test
    void loadTuneComesAfterTheIconButtons() throws Exception {
        runOnEdt(() -> {
            try (Fixture fixture = new Fixture()) {
                java.util.List<String> order = new java.util.ArrayList<>();
                collectButtonNames(fixture.toolbar.getPanel(), order);
                // [tag:ram_write_mode] Write sits after Burn, as on the Lua page, with Auto / Manual right after it
                assertEquals(java.util.Arrays.asList(TuningToolbarWidget.BURN, TuningToolbarWidget.WRITE,
                    WRITE_AUTO, WRITE_MANUAL, TuningToolbarWidget.DISCARD,
                    TuningToolbarWidget.UNDO, TuningToolbarWidget.REDO, LoadTuneHelper.LOAD_TUNE_TEXT), order);
            }
        });
    }

    private static final String WRITE_AUTO = TuneWriteSwitch.LABEL + ": " + TuneWriteSwitch.AUTO;
    private static final String WRITE_MANUAL = TuneWriteSwitch.LABEL + ": " + TuneWriteSwitch.MANUAL;

    @Test
    void writeModeSwitchFollowsWriteInTheMirrorAndPlaceholder() throws Exception {
        runOnEdt(() -> {
            try (Fixture fixture = new Fixture()) {
                java.util.List<String> expected = java.util.Arrays.asList(TuningToolbarWidget.BURN,
                    TuningToolbarWidget.WRITE, WRITE_AUTO, WRITE_MANUAL, TuningToolbarWidget.DISCARD,
                    TuningToolbarWidget.UNDO, TuningToolbarWidget.REDO);
                java.util.List<String> mirror = new java.util.ArrayList<>();
                collectButtonNames(fixture.toolbar.createMirrorControls(), mirror);
                assertEquals(expected, mirror);
                java.util.List<String> placeholder = new java.util.ArrayList<>();
                Container placeholderControls = TuningToolbarWidget.createPlaceholderControls();
                collectButtonNames(placeholderControls, placeholder);
                assertEquals(expected, placeholder);
                assertFalse(findToggle(placeholderControls, WRITE_MANUAL).isEnabled(), "placeholder is inert");

                // [tag:ram_write_mode] every copy follows the one setting
                findToggle(fixture.toolbar.createMirrorControls(), WRITE_MANUAL).doClick();
                assertTrue(findToggle(fixture.toolbar.getPanel(), WRITE_MANUAL).isSelected());
                findToggle(fixture.toolbar.getPanel(), WRITE_AUTO).doClick();
            }
        });
    }

    private static JToggleButton findToggle(Container container, String name) {
        for (Component component : container.getComponents()) {
            if (component instanceof JToggleButton
                && name.equals(((JToggleButton) component).getAccessibleContext().getAccessibleName())) {
                return (JToggleButton) component;
            }
            if (component instanceof Container) {
                JToggleButton found = findToggle((Container) component, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void burnIsOrangeAndWriteIsFilledInTheToolbarItsMirrorAndPlaceholder() throws Exception {
        runOnEdt(() -> {
            try (Fixture fixture = new Fixture()) {
                // [tag:ram_write_mode] filled buttons make on and off easy to tell apart; disabled keeps the neutral look
                for (Container controls : new Container[]{fixture.toolbar.getPanel(),
                    fixture.toolbar.createMirrorControls(), TuningToolbarWidget.createPlaceholderControls()}) {
                    assertEquals(TuneControlIcons.BURN_STYLE, findButton(controls, TuningToolbarWidget.BURN)
                        .getClientProperty(FlatClientProperties.STYLE_CLASS));
                    JButton write = findButton(controls, TuningToolbarWidget.WRITE);
                    assertEquals(TuneControlIcons.WRITE_STYLE, write.getClientProperty(FlatClientProperties.STYLE_CLASS));
                    // a JoinedButtons group would make it a flat toolbar button, which paints no fill
                    assertFalse(write.getParent() instanceof com.rusefi.ui.widgets.JoinedButtons);
                    assertNull(write.getClientProperty(FlatClientProperties.BUTTON_TYPE));
                }
            }
        });
    }

    private static void collectButtonNames(Container container, java.util.List<String> names) {
        for (Component component : container.getComponents()) {
            if (component instanceof AbstractButton) {
                names.add(((AbstractButton) component).getAccessibleContext().getAccessibleName());
            } else if (component instanceof Container) {
                collectButtonNames((Container) component, names);
            }
        }
    }

    @Test
    void remoteTuneAdoptionDoesNotUploadOrHideUnburnedChanges() throws Exception {
        runOnEdt(() -> {
            try (Fixture fixture = new Fixture()) {
                assertNull(fixture.toolbar.remoteTuningBlockReason(fixture.session.get()));
                ConfigurationImage remote = ConfigurationImageTestHelper.newLittleEndian(fixture.b);
                fixture.toolbar.adoptRemoteTune(remote, null);

                assertArrayEquals(fixture.b, fixture.session.get().getContent());
                assertTrue(fixture.toolbar.hasUnsavedChanges(fixture.session.get()));
                assertFalse(fixture.toolbar.isUploadTimerRunningForUnitTest());
                assertEquals(0, fixture.protocol.writeCount);
                assertNotNull(fixture.toolbar.remoteTuningBlockReason(fixture.session.get()));
                assertFalse(fixture.toolbar.isRemoteTuneAdoptionReady(false, null));
                assertFalse(fixture.toolbar.isRemoteTuneAdoptionReady(false, fixture.toolbar.getBaselineImage()),
                    "do not overwrite edits outside the mirror");
                assertTrue(fixture.toolbar.isRemoteTuneAdoptionReady(false, remote),
                    "a subsequent remote update can replace the previous mirror even before burn");
                assertTrue(fixture.toolbar.isRemoteTuneAdoptionReady(true, null));
            }
        });
    }

    @Test
    void remoteSnapshotsUpdateTheVisibleTuningFieldWithoutWritingBack() throws Exception {
        runOnEdt(() -> {
            try (Fixture fixture = new Fixture(realIni(), Runnable::run)) {
                ConnectionStatusLogic connection = ConnectionStatusLogic.INSTANCE;
                ConnectionStatusValue previous = connection.getValue();
                connection.setValue(ConnectionStatusValue.CONNECTED);
                TuningPane pane = new TuningPane(fixture.context);
                try {
                    pane.navigateToField("fuelDialog", "fuel");
                    assertTrue(hasFieldValue(pane.getContent(), "2"));

                    ConfigurationImage first = ConfigurationImageTestHelper.newLittleEndian(fixture.b);
                    assertTrue(pane.adoptRemoteTune(fixture.protocol, first, null, false, null));
                    assertTrue(hasFieldValue(pane.getContent(), "42"));

                    byte[] bytes = fixture.b.clone();
                    bytes[1] = 43;
                    ConfigurationImage second = ConfigurationImageTestHelper.newLittleEndian(bytes);
                    assertTrue(pane.adoptRemoteTune(fixture.protocol, second, null, false, first));
                    assertTrue(hasFieldValue(pane.getContent(), "43"));
                    assertArrayEquals(bytes, fixture.context.getCurrentConfigurationImage().getContent());
                    assertEquals(0, fixture.protocol.writeCount);
                    assertEquals(0, fixture.protocol.burnCount);
                } finally {
                    pane.destroy();
                    connection.setValue(previous);
                }
            }
        });
    }

    private static boolean hasFieldValue(Component component, String value) {
        if (component instanceof JTextField && value.equals(((JTextField) component).getText())) {
            return true;
        }
        return component instanceof Container && java.util.Arrays.stream(((Container) component).getComponents())
            .anyMatch(child -> hasFieldValue(child, value));
    }

    @Test
    void approvingConnectedRestoreChangesRamButNeverBurns(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        checkConnectedRestore(dir, false);
    }

    @Test
    void editDuringReviewInvalidatesRestoreAndResumesItsUpload(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        checkConnectedRestore(dir, true);
    }

    private static void checkConnectedRestore(java.nio.file.Path dir, boolean editDuringReview) throws Exception {
        IniFileModel ini = realIni();
        com.rusefi.util.RestorePointStore store = new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        Fixture[] fixture = new Fixture[1];
        ArrayBlockingQueue<JComponent> reviewCard = new ArrayBlockingQueue<>(1);
        CountDownLatch finished = new CountDownLatch(1);
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setTuneReviewHost(panel -> {
                    reviewCard.add(panel);
                    return () -> { };
                });
                fixture[0].toolbar.getLoadTuneAction().addPropertyChangeListener(e -> {
                    if ("enabled".equals(e.getPropertyName()) && Boolean.TRUE.equals(e.getNewValue())) {
                        finished.countDown();
                    }
                });
            });
            Fixture current = fixture[0];
            com.rusefi.util.RestorePointStore.RestorePoint point = store.saveAlways(com.rusefi.tune.xml.MsqFactory.valueOf(
                ConfigurationImageTestHelper.newLittleEndian(current.b), ini),
                com.rusefi.util.RestorePointStore.Reason.MANUAL, null);
            runOnEdt(() -> assertTrue(current.toolbar.reviewRestorePoint(point)));
            JComponent review = reviewCard.poll(10, TimeUnit.SECONDS);
            assertNotNull(review);
            runOnEdt(() -> {
                assertEquals(0, current.protocol.writeCount);
                if (editDuringReview) {
                    current.editTo(current.c);
                }
                JButton restore = findButton(review, "Restore selected as changes");
                assertNotNull(restore);
                restore.doClick(0);
            });
            assertTrue(finished.await(10, TimeUnit.SECONDS));
            if (editDuringReview) {
                runOnEdt(() -> {
                    assertArrayEquals(current.a, current.protocol.ram, "the stale approval does not write");
                    assertTrue(current.toolbar.isUploadTimerRunningForUnitTest(), "the edit still needs uploading");
                    current.toolbar.flushUploadTimerForUnitTest();
                });
            }
            assertArrayEquals(editDuringReview ? current.c : current.b, current.protocol.ram);
            assertArrayEquals(current.a, current.protocol.flash);
            assertEquals(0, current.protocol.burnCount);
            assertEquals(1, store.list(RESTORE_SIGNATURE, "").size(), "restoring does not create a load or burn point");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void tuneLoadCheckpointsFollowConsentAndPrecedeWrites(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        IniFileModel ini = realIni();
        com.rusefi.util.RestorePointStore store = new com.rusefi.util.RestorePointStore(dir.resolve("points"), 50,
            java.time.Clock.systemUTC());
        Fixture[] fixture = new Fixture[1];
        ArrayBlockingQueue<JComponent> reviews = new ArrayBlockingQueue<>(1);
        String path = dir.resolve("new-tune.msq").toString();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setTuneReviewHost(panel -> {
                    reviews.add(panel);
                    return () -> { };
                });
            });
            Fixture current = fixture[0];
            List<Integer> writesAtCheckpoint = new ArrayList<>();
            store.addListener(() -> writesAtCheckpoint.add(current.protocol.writeCount));
            com.rusefi.tune.xml.MsqFactory.valueOf(ConfigurationImageTestHelper.newLittleEndian(current.b), ini)
                .writeXmlFile(path);
            for (String action : List.of("Cancel", "Apply and Burn")) {
                CountDownLatch finished = new CountDownLatch(1);
                runOnEdt(() -> {
                    current.toolbar.getLoadTuneAction().addPropertyChangeListener(e -> {
                        if ("enabled".equals(e.getPropertyName()) && Boolean.TRUE.equals(e.getNewValue())) {
                            finished.countDown();
                        }
                    });
                    if ("Apply and Burn".equals(action)) {
                        byte[] working = current.a.clone();
                        working[1] = 21;
                        current.editTo(working);
                    }
                    assertTrue(current.toolbar.reviewTuneFile(path));
                });
                JComponent review = reviews.poll(10, TimeUnit.SECONDS);
                assertNotNull(review);
                assertTrue(store.list(RESTORE_SIGNATURE, "").isEmpty());
                assertEquals(0, current.protocol.writeCount);
                runOnEdt(() -> {
                    JButton accept = findButton(review, action);
                    assertNotNull(accept);
                    accept.doClick(0);
                });
                assertTrue(finished.await(10, TimeUnit.SECONDS));
            }
            assertArrayEquals(current.b, current.protocol.flash);
            assertEquals(1, current.protocol.burnCount);
            Map<com.rusefi.util.RestorePointStore.Reason, Integer> fuel = new java.util.HashMap<>();
            for (com.rusefi.util.RestorePointStore.RestorePoint point : store.list(RESTORE_SIGNATURE, "")) {
                fuel.put(point.reason, Byte.toUnsignedInt(point.readTune().asImage(ini).getContent()[1]));
            }
            assertEquals(Map.of(com.rusefi.util.RestorePointStore.Reason.BEFORE_LOAD, 21,
                com.rusefi.util.RestorePointStore.Reason.BEFORE_BURN, 2), fuel);
            assertEquals(List.of(0, 0), writesAtCheckpoint, "both checkpoints precede the first RAM write");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void loadingTuneWritesRamAndRequiresExplicitBurn() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                TuningToolbarWidget.uploadLoadedTune(current.protocol, ConfigurationImageTestHelper.newLittleEndian(current.b));

                assertArrayEquals(current.b, current.protocol.ram);
                // Reviewed Load Tune only applies to RAM; flash stays unchanged (#10567).
                assertArrayEquals(current.a, current.protocol.flash);
                assertEquals(0, current.protocol.burnCount);
            }
        });
    }

    @Test
    void mixedPageReviewDoesNotWriteUntilAcceptedAndRequiresAnExplicitBurn() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
                when(meta.getnPages()).thenReturn(2);
                when(meta.getPageIdentifier(1)).thenReturn(LUA_PAGE);
                when(meta.getPageSize(1)).thenReturn(8);
                when(meta.getBurnCommand(1)).thenReturn("B");
                when(current.ini.getMetaInfo()).thenReturn(meta);
                StringIniField lua = new StringIniField("luaScript", 0, 8);
                lua.setPageIndex(LUA_PAGE);
                ScalarIniField scalar = new ScalarIniField("fuelSetting", 1, "", FieldType.UINT8, 1, "0", 0);
                when(current.ini.getAllIniFields()).thenReturn(Map.of(scalar.getName(), scalar));
                when(current.ini.getSecondaryIniFields()).thenReturn(Map.of(lua.getName(), lua));
                ConfigurationImage previous = ConfigurationImageTestHelper.newLittleEndian(new byte[8]);
                ConfigurationImage next = ConfigurationImageTestHelper.newLittleEndian(new byte[]{'x', 0, 0, 0, 0, 0, 0, 0});
                ConfigurationImage main = current.protocol.getControllerConfiguration().clone();
                ConfigurationImage nextMain = ConfigurationImageTestHelper.newLittleEndian(current.b);
                Map<Integer, ConfigurationImage> original = Map.of(0, main, LUA_PAGE, previous);
                Map<Integer, ConfigurationImage> incoming = Map.of(0, nextMain, LUA_PAGE, next);
                TuneLoadPlan plan = TuneLoadPlan.create(current.ini, original, incoming, List.of());
                assertEquals(2, plan.changes().size());

                TuningToolbarWidget.applyReviewedTuneToRam(current.protocol, plan, null, original,
                    () -> fail("Cancelled preview must not write."));
                TuningToolbarWidget.applyReviewedTuneToRam(current.protocol, plan, Set.of(), original,
                    () -> fail("An empty selection must not write."));
                current.protocol.luaRam[0] = 'z';
                assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.applyReviewedTuneToRam(
                    current.protocol, plan, Set.copyOf(plan.changes()), original, () -> fail("Stale preview must not write.")));
                assertEquals(0, current.protocol.writeCount);
                current.protocol.luaRam[0] = 0;

                AtomicBoolean invalidated = new AtomicBoolean();
                current.protocol.onLuaRead = () -> invalidated.set(true);
                assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.applyReviewedTuneToRam(
                    current.protocol, plan, Set.copyOf(plan.changes()), original, () -> {
                        if (invalidated.get()) {
                            throw new IllegalStateException("Review invalidated while reading the ECU.");
                        }
                    }));
                assertEquals(0, current.protocol.writeCount);
                current.protocol.onLuaRead = () -> {};

                TuningToolbarWidget.applyReviewedTuneToRam(current.protocol, plan, Set.copyOf(plan.changes()), original, () -> {});
                assertArrayEquals(current.b, current.protocol.ram);
                assertArrayEquals(current.a, current.protocol.flash);
                assertEquals('x', current.protocol.luaRam[0]);
                assertEquals(0, current.protocol.luaFlash[0]);
                assertEquals(0, current.protocol.burnCount);
                current.toolbar.adoptReviewedTune(current.calibration, new AtomicReference<>(), current.ini,
                    original, incoming);
                button(current.toolbar, "Undo").doClick(0);
                assertArrayEquals(current.a, current.protocol.ram);
                assertEquals(0, current.protocol.luaRam[0]);
                assertEquals(0, current.protocol.burnCount);
                button(current.toolbar, "Redo").doClick(0);
                assertArrayEquals(current.b, current.protocol.ram);
                assertEquals('x', current.protocol.luaRam[0]);
                assertEquals(0, current.protocol.burnCount);
                assertTrue(current.toolbar.hasUnsavedFileChanges(nextMain));
                button(current.toolbar, "Burn to ECU").doClick();
                assertEquals('x', current.protocol.luaFlash[0]);
                assertEquals(2, current.protocol.burnCount);
                assertArrayEquals(current.b, current.protocol.flash);
                assertTrue(current.toolbar.hasUnsavedFileChanges(nextMain));
            }
        });
    }

    @Test
    void explicitReviewBurnPersistsOnlySelectedChangesAndKeepsExistingRamBytes() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
                when(meta.getnPages()).thenReturn(2);
                when(meta.getPageIdentifier(1)).thenReturn(LUA_PAGE);
                when(meta.getPageSize(1)).thenReturn(8);
                when(meta.getBurnCommand(1)).thenReturn("B");
                when(current.ini.getMetaInfo()).thenReturn(meta);
                ScalarIniField selected = new ScalarIniField("selectedSetting", 1, "", FieldType.UINT8, 1, "0", 0);
                ScalarIniField unselected = new ScalarIniField("unselectedSetting", 4, "", FieldType.UINT8, 1, "0", 0);
                StringIniField lua = new StringIniField("luaScript", 0, 8);
                lua.setPageIndex(LUA_PAGE);
                when(current.ini.getAllIniFields()).thenReturn(Map.of(
                    selected.getName(), selected, unselected.getName(), unselected));
                when(current.ini.getSecondaryIniFields()).thenReturn(Map.of(lua.getName(), lua));

                byte[] ecuRam = current.a.clone();
                ecuRam[7] = 99; // an ECU-side RAM edit already present before this review
                current.protocol.uploadChangesWithoutBurn(ConfigurationImageTestHelper.newLittleEndian(ecuRam));
                ConfigurationImage main = current.protocol.getControllerConfiguration().clone();
                ConfigurationImage incomingMain = main.clone();
                incomingMain.getContent()[1] = 42;
                incomingMain.getContent()[4] = 77;
                ConfigurationImage oldLua = ConfigurationImageTestHelper.newLittleEndian(new byte[8]);
                ConfigurationImage incomingLua = ConfigurationImageTestHelper.newLittleEndian(
                    new byte[]{'x', 0, 0, 0, 0, 0, 0, 0});
                Map<Integer, ConfigurationImage> devicePages = Map.of(0, main, LUA_PAGE, oldLua);
                Map<Integer, ConfigurationImage> incoming = Map.of(0, incomingMain, LUA_PAGE, incomingLua);
                TuneLoadPlan plan = TuneLoadPlan.create(current.ini, devicePages, incoming, List.of());
                TuneLoadPlan.Change selectedChange = plan.changes().stream()
                    .filter(change -> change.label().equals("selectedSetting")).findFirst().orElseThrow();
                TuneLoadPlan.Change luaChange = plan.changes().stream()
                    .filter(TuneLoadPlan.Change::isLua).findFirst().orElseThrow();

                Map<Integer, ConfigurationImage> target = TuningToolbarWidget.applyReviewedTuneToRam(
                    current.protocol, plan, Set.of(selectedChange, luaChange), devicePages, () -> { });
                assertEquals(42, current.protocol.ram[1]);
                assertEquals(ecuRam[4], current.protocol.ram[4], "unselected tune values must not be applied");
                assertEquals(ecuRam[7], current.protocol.ram[7], "pre-existing ECU RAM edits must be preserved");
                assertEquals('x', current.protocol.luaRam[0]);
                assertEquals(0, current.protocol.burnCount);

                Set<Integer> burnedPages = new java.util.TreeSet<>();
                TuningToolbarWidget.burnReviewedPages(current.protocol, devicePages, target, burnedPages);

                assertEquals(Set.of(0, LUA_PAGE), burnedPages, "only changed review pages should be persisted");
                assertArrayEquals(current.protocol.ram, current.protocol.flash);
                assertEquals('x', current.protocol.luaFlash[0]);
                assertEquals(2, current.protocol.burnCount);
                assertTrue(current.toolbar.hasUnsavedFileChanges(target.get(0)));
            }
        });
    }

    @Test
    void burnDoesNotMarkMainTuneAsSaved() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick();
            });
            runOnEdt(() -> {
                Fixture current = fixture[0];
                assertFalse(current.toolbar.hasUnsavedChanges(current.session.get()));
                assertTrue(current.toolbar.hasUnsavedFileChanges(current.session.get()));
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void failedSecondaryBurnOnlyAcknowledgesMainPage() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
                when(meta.getnPages()).thenReturn(2);
                when(meta.getPageIdentifier(1)).thenReturn(LUA_PAGE);
                when(meta.getBurnCommand(1)).thenReturn("B");
                when(current.ini.getMetaInfo()).thenReturn(meta);
                ConfigurationImage before = current.protocol.getControllerConfiguration().clone();
                ConfigurationImage after = ConfigurationImageTestHelper.newLittleEndian(current.b);
                ConfigurationImage oldLua = ConfigurationImageTestHelper.newLittleEndian(new byte[8]);
                ConfigurationImage newLua = ConfigurationImageTestHelper.newLittleEndian(new byte[]{'x', 0, 0, 0, 0, 0, 0, 0});
                current.protocol.uploadChangesWithoutBurn(after);
                current.protocol.luaRam[0] = 'x';
                current.protocol.failLuaBurn = true;
                Set<Integer> acknowledged = new java.util.TreeSet<>();
                assertThrows(IllegalStateException.class, () -> TuningToolbarWidget.burnReviewedPages(current.protocol,
                    Map.of(0, before, LUA_PAGE, oldLua), Map.of(0, after, LUA_PAGE, newLua), acknowledged));
                assertEquals(Set.of(0), acknowledged);
                assertArrayEquals(current.b, current.protocol.flash);
                assertEquals('x', current.protocol.luaRam[0]);
                assertEquals(0, current.protocol.luaFlash[0]);
            }
        });
    }

    @Test
    void ordinaryPartialBurnOnlyAdvancesAcknowledgedBaselines() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
                when(meta.getnPages()).thenReturn(2);
                when(meta.getPageIdentifier(1)).thenReturn(LUA_PAGE);
                when(meta.getBurnCommand(1)).thenReturn("B");
                when(current.ini.getMetaInfo()).thenReturn(meta);
                current.context.setWorkingSecondaryTunePages(Map.of(LUA_PAGE,
                    ConfigurationImageTestHelper.newLittleEndian(new byte[8])));
                current.toolbar.resetTuneFileBaseline(current.session.get());
                current.context.setWorkingSecondaryTunePages(Map.of(LUA_PAGE,
                    ConfigurationImageTestHelper.newLittleEndian(new byte[]{'x', 0, 0, 0, 0, 0, 0, 0})));
                current.protocol.luaRam[0] = 'x';
                current.protocol.failLuaBurn = true;
                current.editToB();
                current.toolbar.setErrorHandler(message -> {});
                button(current.toolbar, "Burn to ECU").doClick(0);
            });
            runOnEdt(() -> {
                Fixture current = fixture[0];
                assertArrayEquals(current.b, current.protocol.flash);
                assertEquals(0, current.protocol.luaFlash[0]);
                assertArrayEquals(current.b, current.toolbar.getBaselineImage().getContent(),
                    "main flash was acknowledged even though Lua failed");
                assertTrue(current.toolbar.hasUnsavedChanges(current.session.get()));
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void explicitReviewCanBurnSelectedMainSettingsAlreadyInRam() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.protocol.uploadChangesWithoutBurn(ConfigurationImageTestHelper.newLittleEndian(current.b));
                Map<Integer, ConfigurationImage> device = Map.of(0, current.protocol.getControllerConfiguration().clone());
                Set<Integer> acknowledged = new java.util.TreeSet<>();
                TuningToolbarWidget.burnReviewedPages(current.protocol, device, device, acknowledged, true, () -> {});
                assertEquals(Set.of(0), acknowledged);
                assertArrayEquals(current.b, current.protocol.flash);
            }
        });
    }

    @Test
    void burnBeforeDebouncedUpload() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.editToB();
                assertTrue(current.toolbar.isUploadTimerRunningForUnitTest());

                button(current.toolbar, "Burn to ECU").doClick();
                current.toolbar.flushUploadTimerForUnitTest();
            });
            // Burn completion posts the toolbar baseline update to the EDT.
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].b, fixture[0].toolbar.getBaselineImage().getContent());
            // Burn must upload the captured edit before persisting it, even ahead of the debounce.
            assertArrayEquals(fixture[0].b, fixture[0].protocol.ram);
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].b,
                fixture[0].protocol.getControllerConfiguration().getContent());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /** Quitting while a burn runs: the exit prompt's Burn arrives during it, and waits for it. */
    @Test
    void aBurnAskedForDuringABurnRunsOnceItIsDone() throws Exception {
        java.util.ArrayDeque<Runnable> link = new java.util.ArrayDeque<>();
        java.util.concurrent.atomic.AtomicBoolean ran = new java.util.concurrent.atomic.AtomicBoolean();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(link::add);
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick();
                assertTrue(fixture[0].toolbar.hasUnsavedChanges(fixture[0].session.get()), "not burned until done");
                fixture[0].toolbar.burnToEcuAndThen(fixture[0].calibration, () -> ran.set(true));
            });
            for (int i = 0; i < 5; i++) {
                runOnEdt(() -> {
                    while (!link.isEmpty()) {
                        link.poll().run();
                    }
                });
            }
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertTrue(ran.get(), "the exit prompt's Burn exits once the burn is done");
            assertEquals(1, fixture[0].protocol.burnCount, "nothing left to burn after the first");
            runOnEdt(() -> assertFalse(fixture[0].toolbar.hasUnsavedChanges(fixture[0].session.get())));
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /** Exit waits for the running burn, then asks again whether it worked or not. */
    @Test
    void whatWaitsForABurnRunsWhenItEndsEvenIfItFails() throws Exception {
        java.util.ArrayDeque<Runnable> link = new java.util.ArrayDeque<>();
        java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(link::add);
                fixture[0].toolbar.setErrorHandler(message -> { });
                fixture[0].toolbar.whenBurnDone(ran::incrementAndGet);
                assertEquals(1, ran.get(), "no burn running: at once");
                fixture[0].editToB();
                fixture[0].protocol.failBurn = true;
                button(fixture[0].toolbar, "Burn to ECU").doClick();
                assertTrue(fixture[0].toolbar.isBurnInProgress());
                fixture[0].toolbar.whenBurnDone(ran::incrementAndGet);
                assertEquals(1, ran.get(), "waits");
            });
            runOnEdt(() -> {
                while (!link.isEmpty()) {
                    link.poll().run();
                }
            });
            runOnEdt(() -> {
                assertFalse(fixture[0].toolbar.isBurnInProgress());
                assertEquals(2, ran.get(), "run when the failed burn ends");
                assertTrue(fixture[0].toolbar.hasUnsavedChanges(fixture[0].session.get()), "so exit asks again");
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    // [tag:ram_write_mode] Auto / Manual ECU RAM write

    @Test
    void autoWriteSendsEditsAndKeepsWriteOff() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.editToB();
                assertTrue(current.toolbar.isUploadTimerRunningForUnitTest());
                assertFalse(button(current.toolbar, TuningToolbarWidget.WRITE).isEnabled());
                current.toolbar.flushUploadTimerForUnitTest();
                assertArrayEquals(current.b, current.protocol.ram);
                assertFalse(button(current.toolbar, TuningToolbarWidget.WRITE).isEnabled());
            }
        });
    }

    @Test
    void manualEditWaitsForWrite() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                assertFalse(current.toolbar.isUploadTimerRunningForUnitTest());
                // even a debounce left over from Auto does not write
                current.toolbar.flushUploadTimerForUnitTest();
                assertArrayEquals(current.a, current.protocol.ram);
                assertTrue(current.toolbar.hasUnwrittenChanges());
                JButton write = button(current.toolbar, TuningToolbarWidget.WRITE);
                assertTrue(write.isEnabled());
                assertTrue(current.toolbar.getStateLabelTextForUnitTest().startsWith("Changes not written to ECU"),
                    current.toolbar.getStateLabelTextForUnitTest());

                write.doClick();
                assertArrayEquals(current.b, current.protocol.ram);
                // written, not burned
                assertArrayEquals(current.a, current.protocol.flash);
            });
            // the write's completion is posted to the EDT
            runOnEdt(() -> {
                Fixture current = fixture[0];
                assertFalse(current.toolbar.hasUnwrittenChanges());
                assertFalse(button(current.toolbar, TuningToolbarWidget.WRITE).isEnabled());
                assertEquals(TuningToolbarWidget.WRITE_NOTE, current.toolbar.getStateLabelTextForUnitTest());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void manualUndoStaysInTheConsoleUntilWritten() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                button(current.toolbar, TuningToolbarWidget.WRITE).doClick();
                assertArrayEquals(current.b, current.protocol.ram);

                button(current.toolbar, "Undo").doClick();
                assertArrayEquals(current.a, current.session.get().getContent());
                assertArrayEquals(current.b, current.protocol.ram);
                assertTrue(button(current.toolbar, TuningToolbarWidget.WRITE).isEnabled());

                button(current.toolbar, "Redo").doClick();
                assertArrayEquals(current.b, current.session.get().getContent());
                assertFalse(current.toolbar.hasUnwrittenChanges());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void ctrlWWritesInManualOnly() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                Action key = current.toolbar.getPanel().getActionMap().get(TuningToolbarWidget.WRITE_KEY_ACTION);
                assertEquals(TuningToolbarWidget.WRITE_KEY_ACTION, current.toolbar.getPanel()
                    .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(TuningToolbarWidget.WRITE_KEYS.get(0)));
                current.editToB();
                // Auto: the key is passed on, the debounce writes
                assertFalse(key.isEnabled());

                current.toolbar.flushUploadTimerForUnitTest();
                current.context.tuneWriteSettings.setManual(true);
                current.editTo(current.c);
                assertTrue(key.isEnabled());
                key.actionPerformed(null);
                assertArrayEquals(current.c, current.protocol.ram);
            }
        });
    }

    @Test
    void backToAutoWritesWhatManualHeldBack() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                assertArrayEquals(current.a, current.protocol.ram);
                current.context.tuneWriteSettings.setManual(false);
                assertArrayEquals(current.b, current.protocol.ram);
                assertFalse(button(current.toolbar, TuningToolbarWidget.WRITE).isEnabled());
            }
        });
    }

    @Test
    void manualBurnWritesThenBurns() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                fixture[0].context.tuneWriteSettings.setManual(true);
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick();
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].b, fixture[0].protocol.ram);
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            runOnEdt(() -> {
                assertFalse(fixture[0].toolbar.hasUnwrittenChanges());
                // the mocked .ini makes no restore point and counts no values
                assertEquals("Wrote the changes to ECU RAM, then burned",
                    fixture[0].toolbar.getStateLabelTextForUnitTest());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /** Manual: b written to RAM, then c typed but not written. */
    private static Fixture writtenThenEdited() {
        Fixture current = new Fixture();
        current.context.tuneWriteSettings.setManual(true);
        current.editToB();
        button(current.toolbar, TuningToolbarWidget.WRITE).doClick();
        current.toolbar.flushBeforeNavigate();
        current.editTo(current.c);
        return current;
    }

    private static JMenuItem discardItem(TuningToolbarWidget toolbar, String name) {
        JPopupMenu menu = toolbar.getLastDiscardMenuForUnitTest();
        assertNotNull(menu, "Discard showed no menu");
        for (Component item : menu.getComponents()) {
            if (item instanceof JMenuItem && name.equals(((JMenuItem) item).getAccessibleContext().getAccessibleName())) {
                return (JMenuItem) item;
            }
        }
        throw new AssertionError("no " + name + " in the Discard menu");
    }

    @Test
    void manualDiscardUnwrittenGoesBackToEcuRamAndCanBeUndone() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = writtenThenEdited()) {
                button(current.toolbar, TuningToolbarWidget.DISCARD).doClick();
                // only the menu: nothing discarded yet
                assertArrayEquals(current.c, current.session.get().getContent());

                discardItem(current.toolbar, TuningToolbarWidget.DISCARD_UNWRITTEN).doClick();
                assertArrayEquals(current.b, current.session.get().getContent());
                assertArrayEquals(current.b, current.protocol.ram);
                assertArrayEquals(current.a, current.protocol.flash);
                assertFalse(current.toolbar.hasUnwrittenChanges());

                button(current.toolbar, "Undo").doClick();
                assertArrayEquals(current.c, current.session.get().getContent());
                assertTrue(current.toolbar.hasUnwrittenChanges());
                assertArrayEquals(current.b, current.protocol.ram);
            }
        });
    }

    @Test
    void manualDiscardSinceBurnRestoresRamToo() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = writtenThenEdited();
                button(fixture[0].toolbar, TuningToolbarWidget.DISCARD).doClick();
                discardItem(fixture[0].toolbar, TuningToolbarWidget.DISCARD_SINCE_BURN).doClick();
                assertArrayEquals(fixture[0].a, fixture[0].session.get().getContent());
                assertArrayEquals(fixture[0].a, fixture[0].protocol.ram);
            });
            runOnEdt(() -> {
                assertFalse(fixture[0].toolbar.hasUnwrittenChanges());
                assertEquals("", fixture[0].toolbar.getStateLabelTextForUnitTest());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void manualDiscardWithNothingWrittenNeedsNoMenu() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                // RAM still has the burned tune: both choices would be the same
                button(current.toolbar, TuningToolbarWidget.DISCARD).doClick();
                assertNull(current.toolbar.getLastDiscardMenuForUnitTest());
                assertArrayEquals(current.a, current.session.get().getContent());
            }
        });
    }

    // [tag:ram_write_mode] leaving the ECU with unwritten values

    @Test
    void leavingWithUnwrittenValuesCanWriteThemFirst() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<String[]> asked = new ArrayList<>();
        boolean[] left = {false};
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                fixture[0].context.tuneWriteSettings.setManual(true);
                fixture[0].editToB();
                fixture[0].toolbar.setUnwrittenQuestionForUnitTest((parent, message, options) -> {
                    asked.add(options);
                    return 0;
                });
                fixture[0].toolbar.confirmUnwrittenThen("disconnect", () -> {
                    // ECU RAM has the edit before the console leaves
                    assertArrayEquals(fixture[0].b, fixture[0].protocol.ram);
                    left[0] = true;
                });
            });
            // the write's completion, then the disconnect, run on the EDT
            runOnEdt(() -> { });
            assertTrue(left[0]);
            assertEquals(1, asked.size());
            assertEquals(java.util.Arrays.asList("Write and disconnect", "Discard", "Cancel"),
                java.util.Arrays.asList(asked.get(0)));
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void leavingWithUnwrittenValuesCanDiscardThem() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                current.toolbar.setUnwrittenQuestionForUnitTest((parent, message, options) -> 1);
                boolean[] left = {false};
                current.toolbar.confirmUnwrittenThen("disconnect", () -> left[0] = true);
                assertTrue(left[0]);
                assertArrayEquals(current.a, current.session.get().getContent());
                assertArrayEquals(current.a, current.protocol.ram);
                assertFalse(current.toolbar.hasUnwrittenChanges());
            }
        });
    }

    @Test
    void leavingWithUnwrittenValuesCanBeCancelled() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.context.tuneWriteSettings.setManual(true);
                current.editToB();
                for (int answer : new int[]{2, JOptionPane.CLOSED_OPTION}) {
                    current.toolbar.setUnwrittenQuestionForUnitTest((parent, message, options) -> answer);
                    current.toolbar.confirmUnwrittenThen("disconnect", () -> fail("left after " + answer));
                }
                assertArrayEquals(current.b, current.session.get().getContent());
                assertTrue(current.toolbar.hasUnwrittenChanges());
            }
        });
    }

    @Test
    void leavingWithNothingUnwrittenAsksNothing() throws Exception {
        runOnEdt(() -> {
            try (Fixture current = new Fixture()) {
                current.toolbar.setUnwrittenQuestionForUnitTest((parent, message, options) -> {
                    throw new AssertionError("asked in Auto");
                });
                current.editToB(); // Auto: the debounce writes it
                boolean[] left = {false};
                current.toolbar.confirmUnwrittenThen("disconnect", () -> left[0] = true);
                assertTrue(left[0]);

                // the gate is the toolbar's only once the Tuning tab installs it
                boolean[] direct = {false};
                current.context.confirmUnwrittenChanges("disconnect", () -> direct[0] = true);
                assertTrue(direct[0]);
            }
        });
    }

    @Test
    void unwrittenQuestionWording() {
        assertEquals("3 values have not been written to the ECU. It is still running the old values.",
            TuningToolbarWidget.unwrittenQuestionText(3));
        assertEquals("1 value has not been written to the ECU. It is still running the old values.",
            TuningToolbarWidget.unwrittenQuestionText(1));
        assertEquals("Some changes have not been written to the ECU. It is still running the old values.",
            TuningToolbarWidget.unwrittenQuestionText(0));
    }

    @Test
    void discardMenuTextCountsValues() {
        assertEquals("<html><b>Discard unwritten changes (3)</b><br>Back</html>",
            TuningToolbarWidget.discardMenuText(TuningToolbarWidget.DISCARD_UNWRITTEN, 3, "Back"));
        assertEquals("<html><b>Discard unwritten changes</b><br>Back</html>",
            TuningToolbarWidget.discardMenuText(TuningToolbarWidget.DISCARD_UNWRITTEN, 0, "Back"));
    }

    private static final String RESTORE_SIGNATURE = "rusEFI master.2026.11.20.uaefi.123";

    @Test
    void burningDoesNotSaveTheTuneFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(realIni(), Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(new com.rusefi.util.RestorePointStore(
                    dir.resolve("points"), 50, java.time.Clock.systemUTC()));
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick(0);
            });

            java.util.concurrent.CountDownLatch saved = new java.util.concurrent.CountDownLatch(1);
            runOnEdt(() -> {
                Fixture current = fixture[0];
                // Settle the undo debounce without waiting on the Swing timer.
                current.toolbar.flushBeforeNavigate();
                assertFalse(current.toolbar.hasUnsavedChanges(current.session.get()));
                assertTrue(current.toolbar.hasUnsavedFileChanges(current.session.get()));
                assertNull(current.toolbar.remoteTuningBlockReason(current.session.get()),
                    "sharing a burned tune does not require saving an MSQ");
                assertTrue(current.toolbar.isRemoteTuneAdoptionReady(false, null),
                    "handing the tune back must also work without a saved MSQ");
                current.toolbar.saveTuneToPathAndThen(current.calibration, dir.resolve("saved.msq").toString(), saved::countDown);
            });
            assertTrue(saved.await(10, java.util.concurrent.TimeUnit.SECONDS));
            runOnEdt(() -> assertFalse(fixture[0].toolbar.hasUnsavedFileChanges(fixture[0].session.get())));
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /** 8 bytes like the fixture's images; "fuel" is byte 1 (2 in a, 42 in b). */
    private static IniFileModel realIni() {
        return realIni("");
    }

    /** {@code extra}: more [Constants] lines, e.g. a Vehicle Name in bytes 4-7 */
    private static IniFileModel realIni(String extra) {
        String text = "[Constants]\n"
            + "signature = \"" + RESTORE_SIGNATURE + "\"\n"
            + "blockingFactor = 64\nnPages = 1\npageSize = 8\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "fuel = scalar, U08, 1, \"ms\", 1, 0, 0, 255, 0\n"
            + extra
            + "[UserDefined]\ndialog = fuelDialog, \"Fuel settings\"\nfield = \"Fuel\", fuel\n"
            + "[Menu]\nmenuDialog = main\nmenu = \"Setup\"\nsubMenu = fuelDialog, \"Fuel settings\"\n";
        try {
            com.opensr5.ini.RawIniFile raw = com.rusefi.ini.reader.IniFileReaderUtil.read(
                new java.io.ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            return com.rusefi.ini.reader.IniFileReaderUtil.readIniFile(raw, "restore-test.ini",
                new com.opensr5.ini.IniFileMetaInfoImpl(raw));
        } catch (Throwable e) {
            throw new AssertionError("test .ini", e);
        }
    }

    /** [tag:restore_points] */
    @Test
    void burnKeepsTheEcuTuneItReplacesAsARestorePoint(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        java.util.concurrent.atomic.AtomicInteger opened = new java.util.concurrent.atomic.AtomicInteger();
        JComponent[] mirror = new JComponent[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setShowRestorePoints(opened::incrementAndGet);
                mirror[0] = fixture[0].toolbar.createMirrorControls();
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick();
                fixture[0].toolbar.flushUploadTimerForUnitTest();
            });
            runOnEdt(() -> {
                // step 5: the note says the previous tune is kept, its link opens the restore points
                JLabel note = noteLabel(fixture[0].toolbar);
                assertTrue(note.getText().contains(TuningToolbarWidget.BURN_NOTE), note.getText());
                assertTrue(note.getText().contains("Restore points"));
                click(note);
                assertEquals(1, opened.get());
                JLabel onGauges = com.rusefi.ui.util.UiUtils.getAllComponents(mirror[0]).stream()
                    .filter(c -> c instanceof JLabel).map(c -> (JLabel) c).findFirst()
                    .orElseThrow(AssertionError::new);
                assertEquals(note.getText(), onGauges.getText(), "the Gauges toolbar repeats the note");
                click(onGauges);
                assertEquals(2, opened.get(), "and its link");
                fixture[0].toolbar.refreshState();
                assertNull(fixture[0].toolbar.getNoteActionForTests(), "the state replaces the note and its link");
                click(note);
                assertEquals(2, opened.get());
            });
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            List<com.rusefi.util.RestorePointStore.RestorePoint> points = store.list(RESTORE_SIGNATURE, "");
            assertEquals(1, points.size());
            assertEquals(com.rusefi.util.RestorePointStore.Reason.BEFORE_BURN, points.get(0).reason);
            assertEquals("2", points.get(0).readTune().getConstantsAsMap().get("fuel").getValue(),
                "the ECU's tune before the Burn, not the burned one (42)");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void createRestorePointKeepsTheOpenTuneWithItsNote(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].editToB();
                fixture[0].toolbar.createRestorePoint(fixture[0].calibration, "before idle work");
            });
            // the confirmation is posted to the EDT
            runOnEdt(() -> assertTrue(toolbarTexts(fixture[0].toolbar).contains("Restore point created")));
            List<com.rusefi.util.RestorePointStore.RestorePoint> points = store.list(RESTORE_SIGNATURE, "");
            assertEquals(1, points.size());
            assertEquals(com.rusefi.util.RestorePointStore.Reason.MANUAL, points.get(0).reason);
            assertEquals("before idle work", points.get(0).readNote());
            assertEquals("42", points.get(0).readTune().getConstantsAsMap().get("fuel").getValue(),
                "the open tune, its unburned change too");
            assertArrayEquals(fixture[0].a, fixture[0].protocol.flash, "nothing is burned");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void anEditIsAutosavedWhenTheEditsPause(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                assertFalse(fixture[0].toolbar.isAutosavePendingForTests());
                assertEquals("", fixture[0].toolbar.getAutosaveTextForTests(), "no changes: nothing to say");
                fixture[0].editToB();
                assertTrue(fixture[0].toolbar.isAutosavePendingForTests(), "kept once the edits pause");
                assertEquals("Autosave in a moment…", fixture[0].toolbar.getAutosaveTextForTests());
                // the timer firing
                fixture[0].toolbar.autosaveNow();
                assertFalse(fixture[0].toolbar.isAutosavePendingForTests());
                assertTrue(fixture[0].toolbar.getAutosaveTextForTests().matches("Autosaved \\d\\d:\\d\\d"),
                    fixture[0].toolbar.getAutosaveTextForTests());
                assertTrue(fixture[0].toolbar.autosaveBeforeExit(), "held already: the exit prompt says it is kept");
            });
            List<com.rusefi.util.RestorePointStore.RestorePoint> points = store.list(RESTORE_SIGNATURE, "");
            assertEquals(1, points.size());
            assertEquals(com.rusefi.util.RestorePointStore.Reason.AUTOSAVE, points.get(0).reason);
            assertEquals("42", points.get(0).readTune().getConstantsAsMap().get("fuel").getValue(),
                "the unburned change");
            assertArrayEquals(fixture[0].a, fixture[0].protocol.flash, "an autosave never burns");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void anAutosaveThatCannotBeWrittenSaysSo(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        // a file where the folder should be: nothing can be written under it
        java.nio.file.Path notAFolder = java.nio.file.Files.createFile(dir.resolve("restore_points"));
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(notAFolder, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].editToB();
                assertFalse(fixture[0].toolbar.autosaveBeforeExit(), "the exit prompt must not say it is kept");
                assertEquals("Autosave failed", fixture[0].toolbar.getAutosaveTextForTests());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void anOfflineTuneIsAutosavedToItsFileOnlyWhenOptedIn(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir.resolve("points"), 50, java.time.Clock.systemUTC());
        java.nio.file.Path tuneFile = dir.resolve("street.msq");
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                // [tag:offline_tune] an offline session has the loaded tune's .ini
                fixture[0].context.iniFileState.setIniFileModelForOffline(ini);
                fixture[0].context.setOfflineMode(true);
                fixture[0].context.setTuneFilePath(tuneFile.toString());
                fixture[0].editToB();
                fixture[0].toolbar.autosaveNow();
                assertFalse(java.nio.file.Files.exists(tuneFile), "off by default: only Save writes the file");
                assertTrue(fixture[0].toolbar.hasUnsavedFileChanges(fixture[0].session.get()));

                fixture[0].context.tuneAutosaveSettings.setOfflineFile(true);
                fixture[0].toolbar.autosaveNow();
                assertTrue(java.nio.file.Files.exists(tuneFile), fixture[0].toolbar.getAutosaveTextForTests());
                assertFalse(fixture[0].toolbar.hasUnsavedFileChanges(fixture[0].session.get()),
                    "the file holds the changes: the exit prompt has nothing to ask about the file");
                assertTrue(fixture[0].toolbar.getAutosaveTextForTests().matches("Saved to street\\.msq \\d\\d:\\d\\d"),
                    fixture[0].toolbar.getAutosaveTextForTests());
            });
            assertEquals("42", com.rusefi.tune.xml.Msq.readTune(tuneFile.toString()).getConstantsAsMap().get("fuel")
                .getValue());
            assertEquals(1, store.list(RESTORE_SIGNATURE, "").size(), "kept in Restore Points as well");
            assertArrayEquals(fixture[0].a, fixture[0].protocol.flash, "nothing is burned");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void aConnectedTuneIsNeverAutosavedToAFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        java.nio.file.Path tuneFile = dir.resolve("street.msq");
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(
                    new com.rusefi.util.RestorePointStore(dir.resolve("points"), 50, java.time.Clock.systemUTC()));
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].context.setTuneFilePath(tuneFile.toString());
                fixture[0].context.tuneAutosaveSettings.setOfflineFile(true);
                fixture[0].editToB();
                fixture[0].toolbar.autosaveNow();
            });
            assertFalse(java.nio.file.Files.exists(tuneFile), "the setting is for offline tunes only");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void discardedChangesAreKeptInRestorePointsButNotOfferedBack(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir.resolve("points"), 50, java.time.Clock.systemUTC());
        java.nio.file.Path tuneFile = dir.resolve("street.msq");
        IniFileModel ini = realIni();
        List<com.rusefi.util.RestorePointStore.RestorePoint> dismissed = new ArrayList<>();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].toolbar.setDismissAutosave(dismissed::add);
                // offline, with auto-save to the file on: discarded edits must still never reach the file
                fixture[0].context.iniFileState.setIniFileModelForOffline(ini);
                fixture[0].context.setOfflineMode(true);
                fixture[0].context.setTuneFilePath(tuneFile.toString());
                fixture[0].context.tuneAutosaveSettings.setOfflineFile(true);
                // within the autosave delay: not autosaved yet
                fixture[0].editToB();
                button(fixture[0].toolbar, TuningToolbarWidget.DISCARD).doClick();

                assertArrayEquals(fixture[0].a, fixture[0].session.get().getContent(), "discarded");
                assertFalse(fixture[0].toolbar.isAutosavePendingForTests());
                assertEquals("", fixture[0].toolbar.getAutosaveTextForTests(), "no changes left to keep");
                assertTrue(toolbarTexts(fixture[0].toolbar).stream()
                        .anyMatch(text -> text != null && text.contains(TuningToolbarWidget.DISCARD_NOTE)),
                    "says where they went: " + toolbarTexts(fixture[0].toolbar));
                // a refresh with nothing pending keeps the note
                fixture[0].toolbar.refreshState();
                assertNotNull(fixture[0].toolbar.getNoteActionForTests(), "the note's Restore Points link");
            });
            List<com.rusefi.util.RestorePointStore.RestorePoint> points = store.list(RESTORE_SIGNATURE, "");
            assertEquals(1, points.size());
            assertEquals(com.rusefi.util.RestorePointStore.Reason.AUTOSAVE, points.get(0).reason);
            assertEquals("42", points.get(0).readTune().getConstantsAsMap().get("fuel").getValue(),
                "the discarded edit, to undo a mistaken Discard");
            assertEquals(List.of(points.get(0).file), dismissed.stream().map(point -> point.file)
                .collect(java.util.stream.Collectors.toList()), "not offered back on the next connect");
            assertFalse(java.nio.file.Files.exists(tuneFile), "never into the user's tune file");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /**
     * [tag:tune_autosave] Renaming the car, not burned yet: the next session opens the ECU's tune, with the burned
     * name, and looks for that car's autosave.
     */
    @Test
    void aRenamedCarsAutosaveStaysWithTheBurnedName(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni("vehicleName = string, ASCII, 4, 4\n");
        byte[] burned = {1, 2, 3, 4, 'O', 'L', 'D', 0};
        byte[] renamed = {1, 2, 3, 4, 'N', 'E', 'W', 0};
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].session.set(ConfigurationImageTestHelper.newLittleEndian(burned));
                fixture[0].toolbar.setBaselineImage(ConfigurationImageTestHelper.newLittleEndian(burned));
                fixture[0].editTo(renamed);
                assertTrue(fixture[0].toolbar.autosaveBeforeExit());
                assertEquals("OLD", fixture[0].toolbar.openVehicleName(), "what the exit prompt names");
            });
            com.rusefi.tune.xml.Msq next = com.rusefi.tune.xml.MsqFactory.valueOf(
                java.util.Map.of(0, ConfigurationImageTestHelper.newLittleEndian(burned)), ini);
            assertEquals(1, store.autosaveToOffer(next).get().changedSettings, "offered back, the new name with it");
            assertEquals("OLD", store.autosaveToOffer(next).get().vehicleName, "the banner names the car open");
            assertEquals(0, store.list(RESTORE_SIGNATURE, "NEW").size());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    /** [tag:tune_autosave] Burned but never saved to a .msq: the ECU holds it, there is nothing to autosave. */
    @Test
    void aBurnedTuneIsNotAutosavedThoughNotInAFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].editToB();
                fixture[0].toolbar.setBaselineImage(fixture[0].session.get().clone());
                assertTrue(fixture[0].toolbar.hasUnsavedFileChanges(fixture[0].session.get()), "not in a file");
                assertFalse(fixture[0].toolbar.autosaveBeforeExit());
                assertEquals("", fixture[0].toolbar.getAutosaveTextForTests(), "no \"Autosaved\" after a Burn");
            });
            assertEquals(0, store.list(RESTORE_SIGNATURE, "").size());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void theAutosaveLabelWords() {
        assertEquals("", TuningToolbarWidget.autosaveText(TuningToolbarWidget.AutosaveStatus.NONE, null));
        assertEquals("Autosaved", TuningToolbarWidget.autosaveText(TuningToolbarWidget.AutosaveStatus.SAVED, null),
            "held already, time not known");
        assertEquals("Autosaved 14:32", TuningToolbarWidget.autosaveText(TuningToolbarWidget.AutosaveStatus.SAVED,
            java.time.LocalDateTime.of(2026, 12, 18, 14, 32, 5)));
        assertEquals("The changes could not be kept: Access is denied. Click to open Restore Points.",
            TuningToolbarWidget.autosaveTip(TuningToolbarWidget.AutosaveStatus.FAILED, "Access is denied"));
        assertNull(TuningToolbarWidget.autosaveTip(TuningToolbarWidget.AutosaveStatus.NONE, null));
    }

    @Test
    void aTuneWithNoChangesIsNotAutosaved(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(ini, Runnable::run);
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].toolbar.setFileWorkForTests(Runnable::run);
                fixture[0].toolbar.autosaveNow();
                assertFalse(fixture[0].toolbar.autosaveBeforeExit(), "nothing to keep: the exit prompt says nothing");
            });
            assertEquals(0, store.list(RESTORE_SIGNATURE, "").size());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
        assertEquals(0, store.list(RESTORE_SIGNATURE, "").size(), "nor on disconnect");
    }

    @Test
    void unburnedChangesAreAutosavedWhenTheEcuDisconnects(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        IniFileModel ini = realIni();
        Fixture[] fixture = new Fixture[1];
        runOnEdt(() -> {
            fixture[0] = new Fixture(ini, Runnable::run);
            fixture[0].toolbar.setRestorePointStoreForTests(store);
            fixture[0].toolbar.setFileWorkForTests(Runnable::run);
            fixture[0].editToB();
        });
        assertEquals(0, store.list(RESTORE_SIGNATURE, "").size(), "not before the edits pause");
        // close() disconnects
        runOnEdt(fixture[0]::close);
        List<com.rusefi.util.RestorePointStore.RestorePoint> points = store.list(RESTORE_SIGNATURE, "");
        assertEquals(1, points.size());
        assertEquals(com.rusefi.util.RestorePointStore.Reason.AUTOSAVE, points.get(0).reason);
        assertEquals("42", points.get(0).readTune().getConstantsAsMap().get("fuel").getValue());
    }

    private static JLabel noteLabel(TuningToolbarWidget toolbar) {
        for (Component c : com.rusefi.ui.util.UiUtils.getAllComponents(toolbar.getPanel())) {
            if (c instanceof JLabel && ((JLabel) c).getText() != null
                && ((JLabel) c).getText().contains(TuningToolbarWidget.BURN_NOTE)) {
                return (JLabel) c;
            }
        }
        throw new AssertionError("no Burn note in " + toolbarTexts(toolbar));
    }

    private static void click(JLabel label) {
        java.awt.event.MouseEvent click = new java.awt.event.MouseEvent(label, java.awt.event.MouseEvent.MOUSE_CLICKED,
            System.currentTimeMillis(), java.awt.event.InputEvent.BUTTON1_DOWN_MASK, 5, 5, 1, false,
            java.awt.event.MouseEvent.BUTTON1);
        for (java.awt.event.MouseListener listener : label.getMouseListeners()) {
            listener.mouseClicked(click);
        }
    }

    private static List<String> toolbarTexts(TuningToolbarWidget toolbar) {
        List<String> texts = new ArrayList<>();
        for (Component c : com.rusefi.ui.util.UiUtils.getAllComponents(toolbar.getPanel())) {
            if (c instanceof JLabel) {
                texts.add(((JLabel) c).getText());
            }
        }
        return texts;
    }

    @Test
    void aRestorePointThatCannotBeMadeDoesNotStopTheBurn(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws Exception {
        com.rusefi.util.RestorePointStore store =
            new com.rusefi.util.RestorePointStore(dir, 50, java.time.Clock.systemUTC());
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                // the mocked .ini cannot make an .msq
                fixture[0] = new Fixture();
                fixture[0].toolbar.setRestorePointStoreForTests(store);
                fixture[0].editToB();
                button(fixture[0].toolbar, "Burn to ECU").doClick();
                fixture[0].toolbar.flushUploadTimerForUnitTest();
            });
            runOnEdt(() -> assertFalse(toolbarTexts(fixture[0].toolbar).stream()
                .anyMatch(text -> text != null && text.contains(TuningToolbarWidget.BURN_NOTE)),
                "no restore point was made: the note would be wrong"));
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash, "burned anyway");
            try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(dir)) {
                assertEquals(0, files.count());
            }
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void burnUsesAnImmutableSnapshotAndDoesNotCompleteOverNewerEdits() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<Runnable> submitted = new ArrayList<>();
        AtomicBoolean succeeded = new AtomicBoolean();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(submitted::add);
                Fixture current = fixture[0];
                current.editToB();
                current.toolbar.burnToEcuAndThen(current.calibration, () -> succeeded.set(true));

                assertFalse(button(current.toolbar, "Burn to ECU").isEnabled());
                assertFalse(button(current.toolbar, "Discard changes").isEnabled());
                current.session.set(ConfigurationImageTestHelper.newLittleEndian(current.c));
                current.calibration.update((String) null, current.ini, current.session.get());
                current.toolbar.onEdit(ConfigurationImageTestHelper.newLittleEndian(current.b));
                submitted.remove(0).run();
            });
            runOnEdt(() -> { });

            assertArrayEquals(fixture[0].b, fixture[0].protocol.ram);
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].b, fixture[0].toolbar.getBaselineImage().getContent());
            assertArrayEquals(fixture[0].c, fixture[0].session.get().getContent());
            assertFalse(succeeded.get(), "newer edits must suppress the completion callback");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void trackedSaveWaitsForStorageAndKeepsEditsMadeWhileSaving() throws Exception {
        Fixture[] fixture = new Fixture[1];
        AtomicBoolean succeeded = new AtomicBoolean();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                enableTrackedSave(current);
                current.editToB();
                current.protocol.onSavePoll = () -> {
                    assertTrue(current.toolbar.isBurnInProgress());
                    assertArrayEquals(current.a, current.toolbar.getBaselineImage().getContent());
                    current.session.set(ConfigurationImageTestHelper.newLittleEndian(current.c));
                    current.calibration.update((String) null, current.ini, current.session.get());
                    current.toolbar.onEdit(ConfigurationImageTestHelper.newLittleEndian(current.b));
                };
                current.toolbar.burnToEcuAndThen(current.calibration, () -> succeeded.set(true));
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].b, fixture[0].toolbar.getBaselineImage().getContent());
            assertArrayEquals(fixture[0].c, fixture[0].session.get().getContent());
            assertEquals(1, fixture[0].protocol.burnCount);
            assertFalse(succeeded.get());
        } finally {
            if (fixture[0] != null) runOnEdt(fixture[0]::close);
        }
    }

    @Test
    void trackedSaveFailureKeepsTheBurnedBaseline() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                enableTrackedSave(current);
                current.protocol.trackedFailure = true;
                current.toolbar.setErrorHandler(errors::add);
                current.editToB();
                current.toolbar.burnToEcuAndThen(current.calibration, null);
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].a, fixture[0].toolbar.getBaselineImage().getContent());
            assertArrayEquals(fixture[0].a, fixture[0].protocol.flash);
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).contains("storage write failed"), errors.toString());
            assertFalse(fixture[0].protocol.stream.isClosed());
        } finally {
            if (fixture[0] != null) runOnEdt(fixture[0]::close);
        }
    }

    @Test
    void trackedSaveRefreshesFirmwareCorrectionsBeforeAdoptingTheBaseline() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                enableTrackedSave(current);
                current.toolbar.setErrorHandler(errors::add);
                current.editToB();
                current.protocol.onSavePoll = () -> {
                    current.protocol.ram[4] = 55;
                    current.protocol.correctedSave = true;
                };
                current.toolbar.burnToEcuAndThen(current.calibration, null);
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].c, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].c, fixture[0].toolbar.getBaselineImage().getContent());
            assertArrayEquals(fixture[0].c, fixture[0].session.get().getContent());
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).contains("saved corrected settings"), errors.toString());
        } finally {
            if (fixture[0] != null) runOnEdt(fixture[0]::close);
        }
    }

    private static void enableTrackedSave(Fixture fixture) {
        com.opensr5.ini.IniFileMetaInfo meta = org.mockito.Mockito.mock(com.opensr5.ini.IniFileMetaInfo.class);
        when(fixture.ini.getMetaInfo()).thenReturn(meta);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(8);
        fixture.protocol.trackedSave = true;
    }

    /** [tag:undo_boundary] Quick one-shot table operations, each ended as TuningPane does, undo one by one. */
    @Test
    void editsEndedByUndoBoundariesUndoOneByOne() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                for (byte[][] step : new byte[][][]{{current.a, current.b}, {current.b, current.c}}) {
                    // well inside the toolbar's idle window, which alone would merge them
                    current.toolbar.flushBeforeNavigate();
                    current.session.set(ConfigurationImageTestHelper.newLittleEndian(step[1]));
                    current.calibration.update((String) null, current.ini, current.session.get());
                    current.toolbar.onEdit(ConfigurationImageTestHelper.newLittleEndian(step[0]));
                    current.toolbar.flushBeforeNavigate();
                }
                assertFalse(current.toolbar.isUndoTimerRunning());
                button(current.toolbar, "Undo").doClick();
                assertArrayEquals(current.b, current.session.get().getContent());
                button(current.toolbar, "Undo").doClick();
                assertArrayEquals(current.a, current.session.get().getContent());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void undoDuringBurnSuppressesExitCallbackForReplacedTune() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<Runnable> submitted = new ArrayList<>();
        AtomicBoolean succeeded = new AtomicBoolean();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(submitted::add);
                Fixture current = fixture[0];
                current.editToB();
                current.toolbar.flushBeforeNavigate();
                current.toolbar.burnToEcuAndThen(current.calibration, () -> succeeded.set(true));
                assertFalse(button(current.toolbar, "Discard changes").isEnabled());

                button(current.toolbar, "Undo").doClick();
                assertArrayEquals(current.a, current.session.get().getContent());
                submitted.remove(0).run();
            });
            runOnEdt(() -> { });

            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].b, fixture[0].toolbar.getBaselineImage().getContent());
            assertFalse(succeeded.get(), "Undo replaced the image while Burn was in flight");
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void failedWriteDoesNotAdvanceTheToolbarBaselineOrReportSuccess() throws Exception {
        assertBurnFailure(false);
    }

    @Test
    void failedBurnDoesNotAdvanceTheToolbarBaselineOrReportSuccess() throws Exception {
        assertBurnFailure(true);
    }

    @Test
    void acknowledgedPageZeroWritesUpdateOnlyTheirDestinationRangeAndKeepLoadedBaseline() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                byte[] source = {90, 91, 92, 93, 94};
                current.protocol.writeInBlocks(source, 1, 3, 2, 0);

                byte[] expected = current.a.clone();
                expected[3] = 91;
                expected[4] = 92;
                assertArrayEquals(expected, current.protocol.getControllerConfiguration().getContent());
                assertArrayEquals(current.a, current.protocol.getCachedImage().getContent());

                current.protocol.writeInBlocks(new byte[]{77, 78}, 0, 1, 2, 1);
                assertArrayEquals(expected, current.protocol.getControllerConfiguration().getContent(),
                    "extra-page writes must not mutate the main-page image");
                assertArrayEquals(current.a, current.protocol.getCachedImage().getContent());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void acknowledgedRamChangesCanBeRevertedByTheNextDiff() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.protocol.uploadChangesWithoutBurn(ConfigurationImageTestHelper.newLittleEndian(current.b));
                current.protocol.uploadChangesWithoutBurn(ConfigurationImageTestHelper.newLittleEndian(current.a));

                assertArrayEquals(current.a, current.protocol.ram);
                assertArrayEquals(current.a, current.protocol.getControllerConfiguration().getContent());
                assertEquals(2, current.protocol.writeCount);
                assertArrayEquals(current.a, current.protocol.getCachedImage().getContent());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void pageZeroWriteWithoutLoadedMainImageIsIgnoredByComparisonCache() throws Exception {
        UIContext context = new UIContext();
        context.getLinkManager().setNotifyGlobalStatusOnClose(false);
        FakeProtocol protocol = new FakeProtocol(context.getLinkManager(), null);
        IniFileModel ini = IniFileModelMocks.withGauges();
        when(ini.getBlockingFactor()).thenReturn(64);
        protocol.setIniFileForUnitTest(ini);
        try {
            protocol.writeInBlocks(new byte[]{9, 8}, 0, 0, 2, 0);
            assertNull(protocol.getControllerConfiguration());
        } finally {
            context.getLinkManager().close();
            protocol.stream.close();
        }
    }

    @Test
    void uploadsWithoutLoadedMainImageFailBeforeWritingOrBurning() throws Exception {
        UIContext context = new UIContext();
        context.getLinkManager().setNotifyGlobalStatusOnClose(false);
        FakeProtocol protocol = new FakeProtocol(context.getLinkManager(), null);
        IniFileModel ini = IniFileModelMocks.withGauges();
        when(ini.getBlockingFactor()).thenReturn(64);
        protocol.setIniFileForUnitTest(ini);
        try {
            ConfigurationImage newVersion = ConfigurationImageTestHelper.newLittleEndian(new byte[]{9, 8, 7, 6, 5, 4, 3, 2});

            String expectedMessage = "ECU configuration is not loaded. Wait for loading to finish or reconnect before applying changes.";
            IllegalStateException withoutBurn = assertThrows(IllegalStateException.class,
                () -> protocol.uploadChangesWithoutBurn(newVersion));
            assertEquals(expectedMessage, withoutBurn.getMessage());
            IllegalStateException withBurn = assertThrows(IllegalStateException.class,
                () -> protocol.uploadChanges(newVersion));
            assertEquals(expectedMessage, withBurn.getMessage());

            assertNull(protocol.getControllerConfiguration());
            assertNull(protocol.getCachedImage());
            assertEquals(0, protocol.writeCount);
            assertEquals(0, protocol.burnCount);
        } finally {
            context.getLinkManager().close();
            protocol.stream.close();
        }
    }

    @Test
    void failedDebouncedUploadReportsErrorOnEdt() throws Exception {
        Fixture[] fixture = new Fixture[1];
        AtomicBoolean errorOnEdt = new AtomicBoolean();
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                fixture[0].protocol.failWrite = true;
                fixture[0].toolbar.setErrorHandler(message -> {
                    errors.add(message);
                    errorOnEdt.set(SwingUtilities.isEventDispatchThread());
                });
                fixture[0].editToB();
                fixture[0].toolbar.flushUploadTimerForUnitTest();
            });
            runOnEdt(() -> { });
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).contains("Failed to upload tune"));
            assertTrue(errorOnEdt.get());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void controllerReloadStopsStaleUploadsAndDiscardReturnsToReloadedTune() throws Exception {
        runOnEdt(() -> {
            List<Runnable> submitted = new ArrayList<>();
            try (Fixture current = new Fixture(realIni(), submitted::add)) {
                current.editTo(current.c);
                current.toolbar.flushBeforeNavigate();
                assertTrue(button(current.toolbar, "Undo").isEnabled());
                assertTrue(current.toolbar.isUploadTimerRunningForUnitTest());

                // The controller has supplied a different tune while the old edit is debouncing.
                System.arraycopy(current.b, 0, current.protocol.ram, 0, current.b.length);
                current.protocol.setConfigurationImage(ConfigurationImageTestHelper.newLittleEndian(current.b));
                current.session.set(ConfigurationImageTestHelper.newLittleEndian(current.b));
                current.calibration.update((String) null, current.ini, current.session.get());
                current.toolbar.onEcuPageRefresh();

                assertFalse(current.toolbar.isUploadTimerRunningForUnitTest());
                assertFalse(button(current.toolbar, "Undo").isEnabled());
                assertFalse(button(current.toolbar, "Redo").isEnabled());
                assertFalse(current.toolbar.hasUnsavedChanges(current.session.get()));
                assertTrue(current.toolbar.hasUnsavedFileChanges(current.session.get()),
                    "a controller reload must not pretend the tune file was saved");
                assertTrue(submitted.isEmpty(), "reload must not upload or burn the replaced local tune");

                current.editTo(current.c);
                assertTrue(current.toolbar.hasUnsavedChanges(current.session.get()));
                button(current.toolbar, "Discard changes").doClick();
                assertArrayEquals(current.b, current.session.get().getContent());
                assertFalse(current.toolbar.hasUnsavedChanges(current.session.get()));
                assertEquals(1, submitted.size());
                submitted.remove(0).run();
                assertArrayEquals(current.b, current.protocol.ram,
                    "Discard must restore the reloaded tune, not the pre-reload tune");
                assertEquals(0, current.protocol.writeCount);
                assertEquals(0, current.protocol.burnCount);
            }
        });
    }

    @Test
    void discardStopsPendingTimerAndDoesNotUploadObsoleteEdit() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<Runnable> submitted = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(submitted::add);
                Fixture current = fixture[0];
                current.editToB();
                assertTrue(current.toolbar.isUploadTimerRunningForUnitTest());

                button(current.toolbar, "Discard changes").doClick();
                assertFalse(current.toolbar.isUploadTimerRunningForUnitTest());
                assertEquals(1, submitted.size(), "only the restoration upload should be queued");
                submitted.remove(0).run();
                assertArrayEquals(current.a, current.protocol.ram);
                assertEquals(0, current.protocol.burnCount, "Discard must not issue a burn command");
                assertEquals(0, current.protocol.writeCount, "obsolete B must never be written");
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void discardRestorationRunsAfterAnAlreadyQueuedUpload() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<Runnable> submitted = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(submitted::add);
                Fixture current = fixture[0];
                current.editToB();
                current.toolbar.flushUploadTimerForUnitTest();
                button(current.toolbar, "Discard changes").doClick();
                assertEquals(2, submitted.size());

                submitted.remove(0).run();
                assertArrayEquals(current.b, current.protocol.ram);
                submitted.remove(0).run();
                assertArrayEquals(current.a, current.protocol.ram);
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void offlineDiscardDoesNotSubmitEcuRestore() throws Exception {
        Fixture[] fixture = new Fixture[1];
        List<Runnable> submitted = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(submitted::add);
                Fixture current = fixture[0];
                current.editToB();
                current.context.getLinkManager().setBinaryProtocolForTests(null);

                button(current.toolbar, "Discard changes").doClick();

                assertArrayEquals(current.a, current.session.get().getContent());
                assertTrue(submitted.isEmpty());
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void offlineDiscardWithConnectedProtocolDoesNotUploadLocalBaseline() throws Exception {
        runOnEdt(() -> {
            List<Runnable> submitted = new ArrayList<>();
            try (Fixture current = new Fixture(submitted::add)) {
                current.editToB();
                current.context.setOfflineMode(true);

                button(current.toolbar, "Discard changes").doClick();

                assertArrayEquals(current.a, current.session.get().getContent());
                assertTrue(submitted.isEmpty(), "An unreconciled offline tune must not reach the connected ECU");
                assertEquals(0, current.protocol.writeCount);
                assertEquals(0, current.protocol.burnCount);
            }
        });
    }

    @Test
    void queuedDiscardSkipsRestorationAfterSwitchingOffline() throws Exception {
        runOnEdt(() -> {
            List<Runnable> submitted = new ArrayList<>();
            try (Fixture current = new Fixture(submitted::add)) {
                current.editToB();
                current.toolbar.flushUploadTimerForUnitTest();
                submitted.remove(0).run();
                button(current.toolbar, "Discard changes").doClick();
                assertEquals(1, submitted.size());
                current.context.setOfflineMode(true);

                submitted.remove(0).run();

                assertArrayEquals(current.a, current.session.get().getContent());
                assertArrayEquals(current.b, current.protocol.ram, "Queued restore must respect the offline transition");
                assertEquals(1, current.protocol.writeCount);
                assertEquals(0, current.protocol.burnCount);
            }
        });
    }

    @Test
    void failedDiscardRestoreReportsOnEdtWithoutBurning() throws Exception {
        Fixture[] fixture = new Fixture[1];
        AtomicBoolean errorOnEdt = new AtomicBoolean();
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.editToB();
                current.toolbar.flushUploadTimerForUnitTest();
                current.protocol.failWrite = true;
                current.toolbar.setErrorHandler(message -> {
                    errors.add(message);
                    errorOnEdt.set(SwingUtilities.isEventDispatchThread());
                });

                button(current.toolbar, "Discard changes").doClick();
            });
            runOnEdt(() -> { });

            assertArrayEquals(fixture[0].a, fixture[0].session.get().getContent());
            assertArrayEquals(fixture[0].b, fixture[0].protocol.ram);
            assertArrayEquals(fixture[0].a, fixture[0].protocol.flash);
            assertEquals(0, fixture[0].protocol.burnCount);
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).contains("Failed to restore tune to ECU"));
            assertTrue(errorOnEdt.get());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void discardSubmissionFailureReportsOnEdtAfterLocalRestore() throws Exception {
        Fixture[] fixture = new Fixture[1];
        AtomicBoolean errorOnEdt = new AtomicBoolean();
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture(operation -> {
                    throw new IllegalStateException("queue unavailable");
                });
                Fixture current = fixture[0];
                current.toolbar.setErrorHandler(message -> {
                    errors.add(message);
                    errorOnEdt.set(SwingUtilities.isEventDispatchThread());
                });
                current.editToB();

                button(current.toolbar, "Discard changes").doClick();

                assertArrayEquals(current.a, current.session.get().getContent());
            });
            runOnEdt(() -> { });
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).contains("queue unavailable"));
            assertTrue(errorOnEdt.get());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    private static void assertBurnFailure(boolean failBurn) throws Exception {
        Fixture[] fixture = new Fixture[1];
        AtomicBoolean succeeded = new AtomicBoolean();
        List<String> errors = new ArrayList<>();
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.protocol.failWrite = !failBurn;
                current.protocol.failBurn = failBurn;
                current.toolbar.setErrorHandler(errors::add);
                current.editToB();
                current.toolbar.burnToEcuAndThen(current.calibration, () -> succeeded.set(true));
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].a, fixture[0].toolbar.getBaselineImage().getContent());
            assertFalse(succeeded.get());
            assertEquals(1, errors.size());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void discardAfterDebouncedUpload() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                current.editToB();
                current.toolbar.flushUploadTimerForUnitTest();
                assertArrayEquals(current.b, current.protocol.ram);
                assertArrayEquals(current.a, current.protocol.flash);

                button(current.toolbar, "Discard changes").doClick();

                // Discard restores the UI and ECU RAM, but does not burn the restoration.
                assertArrayEquals(current.a, current.session.get().getContent());
                assertArrayEquals(current.a, current.calibration.getWorkingImage().getContent());
                assertArrayEquals(current.a, current.protocol.ram);
                assertArrayEquals(current.a, current.protocol.flash);
                assertEquals(0, current.protocol.burnCount);
            });
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    @Test
    void mirrorControlsFollowAndDriveTheToolbar() throws Exception {
        Fixture[] fixture = new Fixture[1];
        try {
            runOnEdt(() -> {
                fixture[0] = new Fixture();
                Fixture current = fixture[0];
                JComponent mirror = current.toolbar.createMirrorControls();
                JButton undo = findButton(mirror, "Undo");
                assertFalse(undo.isEnabled());

                current.editToB();
                current.toolbar.flushBeforeNavigate();
                assertTrue(undo.isEnabled(), "mirror Undo follows the toolbar's");
                assertTrue(findLabelText(mirror).startsWith("Pending changes not burned"));

                findButton(mirror, "Discard changes").doClick();
                assertArrayEquals(current.a, current.session.get().getContent());
                assertFalse(undo.isEnabled());
                assertEquals("", findLabelText(mirror));

                current.editToB();
                findButton(mirror, "Burn to ECU").doClick();
            });
            runOnEdt(() -> { });
            assertArrayEquals(fixture[0].b, fixture[0].protocol.flash);
            assertArrayEquals(fixture[0].b, fixture[0].toolbar.getBaselineImage().getContent());
        } finally {
            if (fixture[0] != null) {
                runOnEdt(fixture[0]::close);
            }
        }
    }

    private static String findLabelText(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel) {
                return ((JLabel) component).getText();
            }
        }
        return null;
    }

    private static void runOnEdt(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
    }

    private static JButton button(TuningToolbarWidget toolbar, String text) {
        return findButton(toolbar.getPanel(), text);
    }

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getAccessibleContext().getAccessibleName())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found = findButton((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static final class Fixture implements AutoCloseable {
        private final byte[] a = {1, 2, 3, 4, 5, 6, 7, 8};
        private final byte[] b = {1, 42, 3, 4, 5, 6, 7, 8};
        private final byte[] c = {1, 42, 3, 4, 55, 6, 7, 8};
        private final UIContext context = new UIContext();
        private final IniFileModel ini;
        private final FakeProtocol protocol;
        private final AtomicReference<ConfigurationImage> session =
            new AtomicReference<>(ConfigurationImageTestHelper.newLittleEndian(a));
        private final CalibrationDialogWidget calibration = new CalibrationDialogWidget(context);
        private final TuningToolbarWidget toolbar;

        private Fixture() {
            this(Runnable::run);
        }

        private Fixture(java.util.function.Consumer<Runnable> submit) {
            this(IniFileModelMocks.withGauges(), submit);
        }

        private Fixture(IniFileModel ini, java.util.function.Consumer<Runnable> submit) {
            this.ini = ini;
            if (org.mockito.Mockito.mockingDetails(ini).isMock()) {
                when(ini.getBlockingFactor()).thenReturn(64);
            }
            context.iniFileState.setIniFileModelForTest(ini);
            context.getLinkManager().setNotifyGlobalStatusOnClose(false);
            protocol = new FakeProtocol(context.getLinkManager(), a);
            protocol.setIniFileForUnitTest(ini);
            context.getLinkManager().setBinaryProtocolForTests(protocol);
            calibration.update((String) null, ini, session.get());
            toolbar = new TuningToolbarWidget(context, calibration, new AtomicReference<>(),
                session, ConfigurationImageTestHelper.newLittleEndian(a), UpdateOperationCallbacks.DUMMY,
                () -> { }, failed -> { }, submit);
        }

        private void editToB() {
            editTo(b);
        }

        private void editTo(byte[] image) {
            session.set(ConfigurationImageTestHelper.newLittleEndian(image));
            calibration.update((String) null, ini, session.get());
            toolbar.onEdit(ConfigurationImageTestHelper.newLittleEndian(a));
        }

        @Override
        public void close() {
            // [tag:tune_autosave] the disconnect's autosave is written before a test's folder is deleted
            toolbar.setFileWorkForTests(Runnable::run);
            toolbar.onDisconnect();
            context.getLinkManager().close();
            protocol.stream.close();
        }
    }

    /** Real BinaryProtocol diff/write/burn/cache logic over a deterministic fake ECU. */
    private static final class FakeProtocol extends BinaryProtocol {
        private final FakeStream stream;
        private final byte[] ram;
        private byte[] flash;
        private final byte[] luaRam = new byte[8];
        private byte[] luaFlash = new byte[8];
        private boolean failWrite;
        private boolean failBurn;
        private boolean failLuaBurn;
        private Runnable onLuaRead = () -> {};
        private int writeCount;
        private int burnCount;
        private boolean trackedSave, trackedFailure, correctedSave;
        private long saveRequest;
        private int saveGeneration, savePage, saveState, savePolls;
        private Runnable onSavePoll = () -> { };

        private FakeProtocol(LinkManager linkManager, byte[] initial) {
            this(linkManager, new FakeStream(), initial);
        }

        private FakeProtocol(LinkManager linkManager, FakeStream stream, byte[] initial) {
            super(linkManager, stream);
            this.stream = stream;
            ram = initial == null ? new byte[8] : initial.clone();
            flash = initial == null ? new byte[8] : initial.clone();
            if (initial != null) {
                setConfigurationImage(ConfigurationImageTestHelper.newLittleEndian(initial));
                cacheCurrentImage();
            }
        }

        @Override
        public byte[] executeCommand(char opcode, byte[] packet, String description, int timeoutMs) {
            if (opcode == com.rusefi.binaryprotocol.TrackedSaveClient.STATUS) {
                if (!trackedSave) return new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND};
                if (ByteBuffer.wrap(packet).getLong(8) != 0) {
                    onSavePoll.run();
                    if (++savePolls >= 2) {
                        saveState = trackedFailure ? 4 : 3;
                        if (!trackedFailure) flash = ram.clone();
                    } else {
                        saveState = 2;
                    }
                }
                return saveReply();
            }
            if (opcode == com.rusefi.binaryprotocol.TrackedSaveClient.BEGIN) {
                ByteBuffer request = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN);
                saveRequest = request.getLong(8);
                saveGeneration++;
                savePage = request.getInt(20);
                saveState = 1;
                burnCount++;
                return saveReply();
            }
            if (opcode == (char) Integration.TS_CHUNK_WRITE_COMMAND) {
                if (failWrite) {
                    stream.close();
                    return null;
                }
                ByteBuffer header = ByteBuffer.wrap(packet).order(getWireByteOrder());
                int page = Short.toUnsignedInt(header.getShort());
                int offset = Short.toUnsignedInt(header.getShort());
                int count = Short.toUnsignedInt(header.getShort());
                if (page == 0) {
                    System.arraycopy(packet, 6, ram, offset, count);
                } else if (page == LUA_PAGE) {
                    System.arraycopy(packet, 6, luaRam, offset, count);
                }
                writeCount++;
            } else if (opcode == (char) Integration.TS_BURN_COMMAND) {
                burnCount++;
                if (failBurn) {
                    stream.close();
                    return null;
                }
                int page = packet == null ? 0 : Short.toUnsignedInt(ByteBuffer.wrap(packet).order(getWireByteOrder()).getShort());
                if (page == LUA_PAGE) {
                    if (failLuaBurn) {
                        return new byte[0];
                    }
                    luaFlash = luaRam.clone();
                } else {
                    flash = ram.clone();
                }
                return new byte[]{(byte) Integration.TS_RESPONSE_BURN_OK};
            }
            return new byte[]{(byte) Integration.TS_RESPONSE_OK};
        }

        private byte[] saveReply() {
            int crc = com.rusefi.binaryprotocol.TrackedSaveClient.crc(ram);
            return ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN)
                .put((byte) 0).put((byte) 1).put((byte) saveState).put((byte) (saveState == 4 ? 7 : 0))
                .put((byte) (correctedSave ? 1 : 0)).putLong(123).putLong(saveRequest)
                .putInt(saveGeneration).putInt(savePage).putInt(crc).array();
        }

        @Override
        public byte[] readFromPage(int page, int offset, int size) {
            if (page == 0 && trackedSave) return java.util.Arrays.copyOfRange(ram, offset, offset + size);
            if (page == LUA_PAGE) {
                onLuaRead.run();
                return java.util.Arrays.copyOfRange(luaRam, offset, offset + size);
            }
            return super.readFromPage(page, offset, size);
        }

        @Override
        public boolean isSinglePageController() {
            return false;
        }
    }

    private static final class FakeStream extends AbstractIoStream {
        private final IncomingDataBuffer buffer = new IncomingDataBuffer("tune test", getStreamStats());

        @Override
        public void setInputListener(DataListener listener) {
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            return buffer;
        }
    }
}
