package com.rusefi.ui.wizard;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.EnumIniField.EnumKeyValueMap;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class WizardContainerTest {
    @Test
    public void progressFiltersMissingOrUnsupportedFlags() {
        UIContext context = new UIContext();
        IniFileModel ini = mock(IniFileModel.class);
        Map<String, Object> fields = new HashMap<>();
        for (WizardStepDescriptor descriptor : WizardCatalog.flaggedSteps()) {
            fields.put(descriptor.flagName, mock(EnumIniField.class));
        }
        fields.remove("wizardCrankTrigger");
        fields.put("wizardCamTrigger", new Object());
        when(ini.findIniField(anyString())).thenAnswer(invocation -> {
            Object field = fields.get(invocation.getArgument(0));
            return field instanceof EnumIniField ? Optional.of(field) : Optional.empty();
        });

        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 9, 10, 11),
            WizardContainer.findVisibleCatalogIndices(context, ini));
    }

    @Test
    public void persistentFlagsDetermineStateEvenAfterAnIncompleteStep() {
        List<WizardProgressPanel.Item> items = WizardContainer.buildProgressItems(
            Arrays.asList(0, 1, 4), 0, flag -> flag.equals("wizardMapSensorType"));

        assertEquals(WizardProgressPanel.State.CURRENT, items.get(0).state);
        assertEquals(WizardProgressPanel.State.UPCOMING, items.get(1).state);
        assertEquals(WizardProgressPanel.State.COMPLETED, items.get(2).state);
    }

    @Test
    public void completionAfterRevisitReturnsToEarliestIncomplete() {
        assertEquals(0, WizardContainer.findFirstIncomplete(
            Arrays.asList(0, 1, 2), index -> index == 1 || index == 2));
        assertEquals(-1, WizardContainer.findFirstIncomplete(
            Arrays.asList(0, 1, 2), index -> true));
    }

    @Test
    public void savingCylinderCountInvalidatesDependentSteps() {
        IniFileModel ini = mock(IniFileModel.class);
        EnumIniField firingOrderFlag = mock(EnumIniField.class);
        EnumIniField ignitionOutputsFlag = mock(EnumIniField.class);
        EnumIniField injectorOutputsFlag = mock(EnumIniField.class);
        ConfigurationImage image = mock(ConfigurationImage.class);
        when(ini.findIniField("wizardFiringOrder")).thenReturn(Optional.of(firingOrderFlag));
        when(ini.findIniField("wizardIgnitionOutputs")).thenReturn(Optional.of(ignitionOutputsFlag));
        when(ini.findIniField("wizardInjectorOutputs")).thenReturn(Optional.of(injectorOutputsFlag));

        WizardContainer.clearDependentWizardFlags("wizardNumberOfCylinders", ini, image);

        verify(image).setBitValue(firingOrderFlag, 0);
        verify(image).setBitValue(ignitionOutputsFlag, 0);
        verify(image).setBitValue(injectorOutputsFlag, 0);
    }

    @Test
    public void olderIniStillOffersDisplacementWithoutOptionalVeStep() {
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.findIniField(anyString())).thenReturn(Optional.empty());
        when(ini.findIniField("wizardDisplacement")).thenReturn(Optional.of(mock(EnumIniField.class)));
        assertEquals(Arrays.asList(3), WizardContainer.findVisibleCatalogIndices(new UIContext(), ini));
    }

    @Test
    public void completingOrSkippingVeRequiresDisplacementConfirmation() {
        Map<Integer, String> values = new TreeMap<>();
        values.put(0, "no");
        values.put(1, "yes");
        EnumIniField displacementFlag = new EnumIniField("wizardDisplacement", 0, FieldType.INT,
            new EnumKeyValueMap(values), 6, 0);
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.findIniField("wizardDisplacement")).thenReturn(Optional.of(displacementFlag));
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[]{-1, -1, -1, -1});
        WizardContainer.clearDependentWizardFlags("wizardVeTable", ini, image);
        assertEquals("\"no\"", ConfigurationImageGetterSetter.getStringValue(displacementFlag, image));
        assertArrayEquals(new byte[]{-65, -1, -1, -1}, image.getContent());
        assertEquals(3, WizardContainer.findFirstIncomplete(Arrays.asList(2, 3, 4), index -> index == 2));
    }

    @Test
    public void oneAndTwoCylindersUseImplicitFiringOrders() {
        assertEquals(0, WizardContainer.implicitFiringOrderOrdinal(1));
        assertEquals(8, WizardContainer.implicitFiringOrderOrdinal(2));
        assertNull(WizardContainer.implicitFiringOrderOrdinal(3));
        assertNull(WizardContainer.implicitFiringOrderOrdinal(4));
    }

    @Test
    public void implicitFiringOrderStepIsNotVisible() {
        List<Integer> oneCylinderSteps = new ArrayList<>(Arrays.asList(0, 1, 2));
        List<Integer> twoCylinderSteps = new ArrayList<>(Arrays.asList(0, 1, 2));
        List<Integer> fourCylinderSteps = new ArrayList<>(Arrays.asList(0, 1, 2));

        WizardContainer.hideImplicitFiringOrderStep(oneCylinderSteps, 1);
        WizardContainer.hideImplicitFiringOrderStep(twoCylinderSteps, 2);
        WizardContainer.hideImplicitFiringOrderStep(fourCylinderSteps, 4);

        assertEquals(Arrays.asList(0, 2), oneCylinderSteps);
        assertEquals(Arrays.asList(0, 2), twoCylinderSteps);
        assertEquals(Arrays.asList(0, 1, 2), fourCylinderSteps);
    }

    @Test
    public void completingCylinderStepWritesImplicitFiringOrderAndFlag() {
        Map<Integer, String> orderValues = new TreeMap<>();
        orderValues.put(0, "One Cylinder");
        orderValues.put(8, "1-2");
        EnumIniField firingOrder = new EnumIniField(
            "firingOrder", 0, FieldType.UINT8, new EnumKeyValueMap(orderValues), 0, 3);

        Map<Integer, String> flagValues = new TreeMap<>();
        flagValues.put(0, "no");
        flagValues.put(1, "yes");
        EnumIniField firingOrderFlag = new EnumIniField(
            "wizardFiringOrder", 4, FieldType.INT, new EnumKeyValueMap(flagValues), 0, 0);

        IniFileModel ini = mock(IniFileModel.class);
        when(ini.findIniField("firingOrder")).thenReturn(Optional.of(firingOrder));
        when(ini.findIniField("wizardFiringOrder")).thenReturn(Optional.of(firingOrderFlag));

        for (String cylinders : Arrays.asList("1", "2")) {
            ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[8]);
            WizardContainer.completeImplicitFiringOrder(
                "wizardNumberOfCylinders", cylinders, ini, image);

            String expectedOrder = orderValues.get(
                WizardContainer.implicitFiringOrderOrdinal(Integer.parseInt(cylinders)));
            assertEquals(expectedOrder,
                AbstractWizardStep.stripQuotes(ConfigurationImageGetterSetter.getStringValue(firingOrder, image)));
            assertEquals("yes",
                AbstractWizardStep.stripQuotes(ConfigurationImageGetterSetter.getStringValue(firingOrderFlag, image)));
        }
    }

    @Test
    public void largerCylinderCountsDoNotCompleteFiringOrder() {
        IniFileModel ini = mock(IniFileModel.class);

        WizardContainer.completeImplicitFiringOrder(
            "wizardNumberOfCylinders", "4", ini, ConfigurationImageTestHelper.newLittleEndian(new byte[1]));

        verify(ini, org.mockito.Mockito.never()).findIniField(anyString());
    }

    @Test
    public void singleStepHidesProgressInBothContainerSizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean compact : Arrays.asList(false, true)) {
                WizardContainer container = new WizardContainer(new UIContext(), compact);
                container.startSingleStep(new StubStep());
                assertFalse(container.isProgressVisibleForTests());
                assertEquals("rusEFI Setup Wizard", container.getWizardTitleForTests());
            }
        });
    }

    @Test
    public void singleStepExitActionLayout() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WizardContainer container = new WizardContainer(new UIContext());
            container.startSingleStep(new StubStep());

            assertEquals(BorderLayout.EAST, container.getExitPanelConstraintForTests());
            assertEquals(BorderLayout.EAST, container.getNavigationConstraintForTests());
        });
    }

    @Test
    public void fullWizardRestoresExitActionLayoutAfterSingleStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WizardContainer container = new WizardContainer(new UIContext());
            container.startSingleStep(new StubStep());
            container.startWizard(true);
            assertEquals(BorderLayout.EAST, container.getExitPanelConstraintForTests());
            assertEquals(BorderLayout.EAST, container.getNavigationConstraintForTests());
        });
    }

    @Test
    public void incompleteFlagsControlAutoLaunchEligibility() throws Exception {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[4]);
        SwingUtilities.invokeAndWait(() -> assertWizardFlagControlsAutoLaunch(FieldType.INT, image, 0));
    }

    @Test
    public void gpec2aWizardReadsPackedByteFlagOnConnect() throws Exception {
        ConfigurationImage image = new ConfigurationImage(new byte[]{0x7f}, ByteOrder.BIG_ENDIAN);
        SwingUtilities.invokeAndWait(() -> assertWizardFlagControlsAutoLaunch(FieldType.UINT8, image, 7));
    }

    private void assertWizardFlagControlsAutoLaunch(FieldType type, ConfigurationImage image, int bitPosition) {
        Map<Integer, String> flagValues = new TreeMap<>();
        flagValues.put(0, "no");
        flagValues.put(1, "yes");
        EnumIniField flag = new EnumIniField(
            "wizardNumberOfCylinders", 0, type, new EnumKeyValueMap(flagValues), bitPosition, 0);

        IniFileModel ini = mock(IniFileModel.class);
        when(ini.findIniField(anyString())).thenReturn(Optional.empty());
        when(ini.findIniField("wizardNumberOfCylinders")).thenReturn(Optional.of(flag));

        BinaryProtocol binaryProtocol = mock(BinaryProtocol.class);
        when(binaryProtocol.getControllerConfiguration()).thenReturn(image);

        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(binaryProtocol);
        WizardContainer container = new WizardContainer(context);
        assertTrue(container.hasIncompleteSteps());

        image.setBitValue(flag, 1);

        assertFalse(container.hasIncompleteSteps());
        container.startSingleStep(new StubStep());
    }

    /**
     * Wizard progress flags are read at their INI field width: a one-byte packed flag
     * (GPEC2A style: big-endian image, U08 bit field) agrees with {@link ConfigurationImage#readNumericValue}.
     */
    @Test
    public void wizardReadsPackedByteFlag() throws Exception {
        Map<Integer, String> flagValues = new TreeMap<>();
        flagValues.put(0, "no");
        flagValues.put(1, "yes");
        EnumIniField flag = new EnumIniField(
            "wizardNumberOfCylinders", 0, FieldType.UINT8, new EnumKeyValueMap(flagValues), 7, 0);

        IniFileModel ini = mock(IniFileModel.class);
        when(ini.findIniField(anyString())).thenReturn(Optional.empty());
        when(ini.findIniField("wizardNumberOfCylinders")).thenReturn(Optional.of(flag));

        // every other bit of the byte is set: only bit 7 is the wizard flag
        ConfigurationImage image = new ConfigurationImage(new byte[]{0x7f}, ByteOrder.BIG_ENDIAN);
        BinaryProtocol binaryProtocol = mock(BinaryProtocol.class);
        when(binaryProtocol.getControllerConfiguration()).thenReturn(image);

        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(binaryProtocol);

        SwingUtilities.invokeAndWait(() -> {
            WizardContainer container = new WizardContainer(context);
            assertEquals(0, image.readNumericValue(flag));
            assertTrue(container.hasIncompleteSteps());

            image.setBitValue(flag, 1);
            assertEquals(1, image.readNumericValue(flag));
            assertFalse(container.hasIncompleteSteps());
            // debug flag labels use the same reader
            assertDoesNotThrow(() -> container.startSingleStep(new StubStep()));
        });
    }

    @Test
    public void autoLaunchOffersCancelAndPersistentDismissal() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WizardContainer container = new WizardContainer(new UIContext());
            AtomicBoolean dontShowAgain = new AtomicBoolean();
            AtomicBoolean exited = new AtomicBoolean();
            container.setOnDontShowAgain(() -> dontShowAgain.set(true));
            container.setOnWizardExit(() -> exited.set(true));

            container.startWizard(true);
            assertEquals("Cancel", container.getCancelButtonTextForTests());
            assertTrue(container.isDontShowAgainVisibleForTests());

            container.clickCancelForTests();
            assertFalse(dontShowAgain.get());
            assertTrue(exited.get());

            exited.set(false);
            container.startWizard(true);
            container.clickDontShowAgainForTests();
            assertTrue(dontShowAgain.get());
            assertTrue(exited.get());

            container.startSingleStep(new StubStep());
            assertEquals("Exit Wizard", container.getCancelButtonTextForTests());
            assertFalse(container.isDontShowAgainVisibleForTests());
        });
    }

    private static final class StubStep implements WizardStep {
        private final JPanel panel = new JPanel();

        @Override public String getTitle() { return "Stub"; }
        @Override public JComponent getPanel() { return panel; }
        @Override public String getWizardFlagFieldName() { return null; }
        @Override public void setOnStepCompleted(java.util.function.Consumer<WizardStepResult> callback) { }
    }
}
