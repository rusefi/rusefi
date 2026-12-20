package com.rusefi.maintenance;

import com.rusefi.ConnectivityContext;
import com.rusefi.PortResult;
import com.rusefi.SerialPortType;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.io.BundleInfo;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

public class FirmwareFlashEligibilityTest {
    @TempDir
    Path temp;

    private final BundleInfo bundle = new BundleInfo("development", null, "test_board");

    @Test
    public void bundledUpdateUsesBundleIdentity() {
        assertSame(bundle, FirmwareFlashEligibility.resolveDestination(null, bundle));
    }

    @Test
    public void explicitArtifactOverridesActiveBundle() {
        BundleInfo destination = FirmwareFlashEligibility.resolveDestination(
            "some/path/rusefi_lts-test_2026-09-09_test_board_123_hash_update.srec", bundle);
        assertNotNull(destination);
        assertEquals("lts-test", destination.getBranchName());
        assertEquals("test_board", destination.getTarget());
    }

    @Test
    public void masterArtifactNormalizesToDevelopment() {
        assertEquals(BundleInfo.DEVELOPMENT, FirmwareFlashEligibility.resolveDestination(
            "rusefi_master_2026-09-09_test_board_123_hash_update.srec", bundle).getBranchName());
    }

    @Test
    public void unknownExplicitArtifactDoesNotBorrowBundleIdentity() {
        assertNull(FirmwareFlashEligibility.resolveDestination("custom.srec", bundle));
    }

    @Test
    public void noProviderRejectsUnknownIdentity() throws IOException {
        withProviders("", () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed(null, null, callbacks));
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't identify the ECU or firmware file"));
        });
    }

    @Test
    public void noProviderRejectsCrossBranchFlash() throws IOException {
        withProviders("", () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed("running development signature",
                "rusefi_lts-26lima_2026-09-09_test_board_123_hash_update.srec", callbacks));
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't identify the ECU or firmware file"));
        });
    }

    @Test
    public void genericPolicyAllowsSameBranchAndOnlyConfirmedForwardSwitches() throws IOException {
        withProviders("", () -> {
            String dev = "rusEFI development.2026.09.09.test_board.hash";
            String lima = "rusEFI lts-26lima.2026.09.09.test_board.hash";
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertTrue(FirmwareFlashEligibility.isAllowed(lima,
                new BundleInfo("lts-26lima", null, "test_board"), false, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(lima,
                new BundleInfo("development", null, "test_board"), false, callbacks));
            assertTrue(FirmwareFlashEligibility.isAllowed(lima,
                new BundleInfo("development", null, "test_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(dev,
                new BundleInfo("lts-26lima", null, "test_board"), true, callbacks));
            assertTrue(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-26lima-dev.2026.09.09.test_board.hash",
                new BundleInfo("development", null, "test_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-26lima-dev.2026.09.09.test_board.hash",
                new BundleInfo("development", null, "test_board"), false, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-26lima-dev.2026.09.09.test_board.hash",
                new BundleInfo("lts-26lima", null, "test_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(dev,
                new BundleInfo("lts-26lima-dev", null, "test_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-26lima-dev.2026.09.09.test_board.hash",
                new BundleInfo("development", null, "other_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(lima,
                new BundleInfo("lts-26lima", null, "other_board"), false, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(lima,
                new BundleInfo("lts-unknown", null, "test_board"), true, callbacks));
        });
    }

    @Test
    public void kansasToLimaNeedsExplicitSupportingPolicyAndIsBoardSpecific() throws IOException {
        withProviders("", () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            String kansas = "rusEFI lts-25kansas.2026.09.09.eligible_board.hash";
            BundleInfo lima = new BundleInfo("lts-26lima", null, "eligible_board");
            assertFalse(FirmwareFlashEligibility.supportsKansasToLima("eligible_board"));
            assertFalse(FirmwareFlashEligibility.isAllowed(kansas, lima, true, callbacks));
            verify(callbacks).firmwareUpdateBlocked("This migration requires an active board firmware policy.");
        });
        withProviders(KansasLimaPolicy.class.getName(), () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            String kansas = "rusEFI lts-25kansas.2026.09.09.eligible_board.hash";
            assertTrue(FirmwareFlashEligibility.isAllowed(kansas,
                new BundleInfo("lts-26lima", null, "eligible_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(kansas,
                new BundleInfo("lts-26lima", null, "eligible_board"), false, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(kansas,
                new BundleInfo("lts-26lima", null, "unrelated_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(kansas,
                new BundleInfo("development", null, "eligible_board"), true, callbacks));
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-26lima.2026.09.09.eligible_board.hash",
                new BundleInfo("lts-25kansas", null, "eligible_board"), true, callbacks));
        });
    }

    @Test
    public void boardPolicyRejectionIsReportedBeforeMigrationCapability() throws IOException {
        withProviders(DenyingKansasLimaPolicy.class.getName(), () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-25kansas.2026.09.09.eligible_board.hash",
                new BundleInfo("lts-26lima", null, "eligible_board"), true, callbacks));
            verify(callbacks).firmwareUpdateBlocked("Kansas update denied by board policy");
        });
    }

    @Test
    public void providerReceivesRunningSignatureAndSelectedDestination() throws IOException {
        withProviders(RejectingPolicy.class.getName(), () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed("running signature",
                "rusefi_lts-test_2026-09-09_test_board_123_hash_update.srec", callbacks));
            verify(callbacks).firmwareUpdateBlocked("running signature -> lts-test");
        });
    }

    @Test
    public void brokenProviderAbortsInsteadOfAllowingFlash() throws IOException {
        assertProviderFailure("does.not.Exist");
    }

    @Test
    public void multipleProvidersAbortInsteadOfSelectingOne() throws IOException {
        assertProviderFailure(RejectingPolicy.class.getName() + "\n" + ThrowingPolicy.class.getName());
    }

    @Test
    public void providerExceptionAbortsInsteadOfAllowingFlash() throws IOException {
        assertProviderFailure(ThrowingPolicy.class.getName());
    }

    @Test
    public void providerCapabilityFailureAbortsInsteadOfAllowingMigration() throws IOException {
        withProviders(ThrowingCapabilityPolicy.class.getName(), () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-25kansas.2026.09.09.eligible_board.hash",
                new BundleInfo("lts-26lima", null, "eligible_board"), true, callbacks));
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't check whether this migration is allowed"));
        });
    }

    @Test
    public void malformedProviderCannotEnableMigration() throws IOException {
        withProviders("does.not.Exist", () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.supportsKansasToLima("eligible_board"));
            assertFalse(FirmwareFlashEligibility.isAllowed(
                "rusEFI lts-25kansas.2026.09.09.eligible_board.hash",
                new BundleInfo("lts-26lima", null, "eligible_board"), true, callbacks));
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't check whether this firmware can be installed"));
        });
    }

    @Test
    public void staleKansasLimaSelectionCannotBeRevalidatedAfterPolicyDisappears() throws IOException {
        String source = "rusEFI lts-25kansas.2026.09.09.eligible_board.hash";
        BundleInfo destination = new BundleInfo("lts-26lima", null, "eligible_board");
        FirmwareSelection[] selection = new FirmwareSelection[1];
        withProviders(KansasLimaPolicy.class.getName(), () -> {
            try {
                Path srec = Files.write(temp.resolve("kansas-lima.srec"), new byte[]{1, 2, 3});
                selection[0] = new FirmwareSelection(source, destination, srec.toString(), null, true);
                assertTrue(selection[0].revalidateForSrec(source, UpdateOperationCallbacks.DUMMY));
            } catch (IOException | java.security.NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        });
        withProviders("", () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(selection[0].revalidateForSrec(source, callbacks));
            verify(callbacks).firmwareUpdateBlocked("This migration requires an active board firmware policy.");
        });
    }

    @Test
    public void directAutomaticApisRejectBeforeHardwareAccess() throws IOException {
        withProviders(RejectingPolicy.class.getName(), () -> {
            for (String port : new String[]{"TEST_SERIAL_PORT", LinkManager.SOCKET_CAN, LinkManager.PCAN, "candleLight:demo"}) {
                LinkManager lm = mock(LinkManager.class);
                BinaryProtocol bp = mock(BinaryProtocol.class);
                bp.signature = "running signature";
                when(lm.getLastTriedPort()).thenReturn(port);
                ConnectivityContext connectivity = mock(ConnectivityContext.class);
                UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
                PortResult ecu = new PortResult(port, SerialPortType.EcuWithOpenblt);
                String file = "rusefi_lts-test_2026-09-09_test_board_123_hash_update.srec";

                if (LinkManager.isCanPort(port)) {
                    assertFalse(FirmwareOperations.flashOpenbltCanAutomatic(null, ecu, bp, lm,
                        callbacks, connectivity, file, CalibrationsHelper.FirmwareUpdatePolicy.FORWARD_MIGRATION));
                    verify(lm).getLastTriedPort();
                } else {
                    assertFalse(FirmwareOperations.flashOpenbltSerialAutomatic(null, ecu, bp, lm,
                        callbacks, connectivity, file));
                }

                verifyNoMoreInteractions(lm);
                verifyNoInteractions(bp, connectivity);
                verify(callbacks).firmwareUpdateBlocked("running signature -> lts-test");
            }
        });
    }

    @Test
    public void automaticDfuRejectsUnidentifiedBinBeforeHardwareAccess() throws IOException {
        withProviders("", () -> {
            BinaryProtocol bp = mock(BinaryProtocol.class);
            bp.signature = "rusEFI development.2026.09.09.test_board.hash";
            LinkManager lm = mock(LinkManager.class);
            ConnectivityContext connectivity = mock(ConnectivityContext.class);
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(DfuFlasher.doAutoDfu(null, new PortResult("TEST_PORT", SerialPortType.Ecu),
                bp, lm, callbacks, connectivity, "custom.bin"));
            verifyNoInteractions(lm, connectivity);
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't identify the ECU or firmware file"));
        });
    }

    private void assertProviderFailure(String providers) throws IOException {
        withProviders(providers, () -> {
            UpdateOperationCallbacks callbacks = mock(UpdateOperationCallbacks.class);
            assertFalse(FirmwareFlashEligibility.isAllowed(null, null, callbacks));
            verify(callbacks).firmwareUpdateBlocked(startsWith("Couldn't check whether this firmware can be installed:"));
        });
    }

    private void withProviders(String providers, Runnable test) throws IOException {
        URL resource = Files.write(temp.resolve("providers"), providers.getBytes(StandardCharsets.UTF_8)).toUri().toURL();
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = new ClassLoader(getClass().getClassLoader()) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                if (name.equals("META-INF/services/" + FirmwareFlashPolicy.class.getName())) {
                    return Collections.enumeration(Collections.singletonList(resource));
                }
                return super.getResources(name);
            }
        };
        try {
            Thread.currentThread().setContextClassLoader(loader);
            test.run();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    public static class RejectingPolicy implements FirmwareFlashPolicy {
        @Override
        public Optional<String> getRejectionReason(String currentSignature, BundleInfo destination) {
            return Optional.of(currentSignature + " -> " + destination.getBranchName());
        }
    }

    public static class ThrowingPolicy implements FirmwareFlashPolicy {
        @Override
        public Optional<String> getRejectionReason(String currentSignature, BundleInfo destination) {
            throw new IllegalStateException("policy failed");
        }
    }

    public static class KansasLimaPolicy implements FirmwareFlashPolicy {
        @Override
        public boolean supportsKansasToLima(String board) {
            return "eligible_board".equals(board);
        }

        @Override
        public Optional<String> getRejectionReason(String currentSignature, BundleInfo destination) {
            return Optional.empty();
        }
    }

    public static class DenyingKansasLimaPolicy extends KansasLimaPolicy {
        @Override
        public Optional<String> getRejectionReason(String currentSignature, BundleInfo destination) {
            if (currentSignature != null && currentSignature.contains("lts-25kansas")
                && destination != null && "lts-26lima".equals(destination.getBranchName())) {
                return Optional.of("Kansas update denied by board policy");
            }
            return Optional.empty();
        }
    }

    public static class ThrowingCapabilityPolicy extends KansasLimaPolicy {
        @Override
        public boolean supportsKansasToLima(String board) {
            throw new IllegalStateException("capability check failed");
        }
    }
}
