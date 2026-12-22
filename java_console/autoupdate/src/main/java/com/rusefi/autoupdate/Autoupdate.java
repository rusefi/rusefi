package com.rusefi.autoupdate;

import com.devexperts.logging.FileLogger;
import com.devexperts.logging.Logging;
import com.rusefi.AutoupdateProperty;
import com.rusefi.core.FindFileHelper;
import com.rusefi.core.io.BundleInfo;
import com.rusefi.core.io.BundleInfoStrategy;
import com.rusefi.core.io.FirmwareBranch;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.core.io.BundleUtil;
import com.rusefi.core.net.ConnectionAndMeta;
import com.rusefi.core.FileUtil;
import com.rusefi.core.IniTokenUtil;
import com.rusefi.core.OsUtil;
import com.rusefi.core.SignatureHelper;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.core.rusEFIVersion;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.core.ui.ErrorMessageHelper;
import org.jetbrains.annotations.NotNull;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.*;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.InvalidPathException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.core.FindFileHelper.findSrecFile;
import static com.rusefi.core.FindFileHelper.findFirmwareFile;

/**
 * Entry point of {@code rusefi_autoupdate.exe} and the coordinator of the console/firmware
 * auto-update user experience.
 * <p>
 * We've given up on complex classloader logic for auto-update and ended up with the
 * {@link #startConsoleAsANewProcess} approach: the updater JVM downloads and unpacks a fresh
 * bundle, then launches the real console as a brand-new process so classloading is never asked
 * to swap classes underneath a running JVM.
 *
 * <h2>User experience overview</h2>
 *
 * <h3>1. Settings that gate auto-update</h3>
 * Auto-update is controlled by <b>two</b> flags — {@link #isAutoUpdateEnabled} requires
 * BOTH to be true:
 * <ul>
 *   <li><b>{@link com.rusefi.AutoupdateProperty} (user preference)</b> — per-installation
 *       toggle persisted in the console's preferences. Users flip this to opt out of
 *       silent updates.</li>
 *   <li><b>{@code autoupdate_bundle} (bundle-level property in {@code shared_io.properties})</b>
 *       — set by whoever ships the bundle. A white-label bundle can hard-disable auto-update
 *       for its users regardless of the per-user preference.</li>
 * </ul>
 *
 * <h3>2. Caps Lock override at launch</h3>
 * When {@code rusefi_autoupdate.exe} starts, {@link #isSkipUpdater} checks the CAPS LOCK
 * key state. If Caps Lock is ON, the updater short-circuits and launches the existing
 * console without any network check — an emergency escape hatch when the user needs to
 * boot the console even if the update servers are unreachable or misbehaving. This is
 * independent of {@link AutoupdateProperty} / {@code autoupdate_bundle} (those only gate
 * the download; Caps Lock skips even the availability check).
 *
 * <h3>3. Launch-time silent update path ({@link #main} / {@link #autoupdate})</h3>
 * When the user double-clicks the bundle's autoupdate exe:
 * <ol>
 *   <li>Read {@link BundleInfo} from the local bundle name.</li>
 *   <li>If auto-update is enabled, {@link #downloadFreshZipFile} downloads the latest
 *       bundle zip (only when server timestamp/size indicate it's newer than the local
 *       copy — see {@link #isNewerAvailable}); otherwise nothing is downloaded.</li>
 *   <li>{@link #unzipAutoUpdate} extracts the bundle over the installation.</li>
  *   <li>{@link #prefetchLastConnectedBoardFirmware} only has a persisted board hint, not
  *       branch identity, so it skips branch-specific firmware prefetch.</li>
 *   <li>{@link #startConsoleAsANewProcess} launches the freshly unpacked console.</li>
 * </ol>
 *
 * <h3>4. In-console UX: tuner update vs ECU update</h3>
 * Wiring lives in {@code MainFrame} and {@code StartupFrame}:
 * <ul>
 *   <li><b>The rusEFI Tuner window ({@code TunerUpdateWindow}, opened from the product name in the
 *       title bar and the Help menu)</b> — updates the bundle
 *       (console + firmware files) from within a running console, without needing to
 *       restart via the autoupdate exe. {@code SoftwareUpdateCoordinator} shares one update
 *       state between the startup screen and {@code MainFrame}.
 *       <ul>
 *         <li>At launch {@code Launcher} runs {@link #checkForUpdate} in the background. The
 *             window offers Download only when a newer bundle exists, and Restart tuner when a
 *             staged update waits for a restart. When {@link #isAutoUpdateEnabled} is true the user is also asked
 *             once per session; otherwise the update is only offered by the title-bar badge and the
 *             window (#9775).</li>
 *         <li>Download runs {@link #runManualUpdate} which — bypassing the
 *             {@link #isAutoUpdateEnabled} gate — calls {@link #performUpdate} to
 *             download+unpack the bundle and stage {@code rusefi_console.jar} as
 *             {@link #PENDING_CONSOLE_JAR} (the running JAR cannot overwrite itself).
 *             Nothing restarts until the user chooses to: the UI then closes through its
 *             normal guarded exit path and calls {@link #startUpdatedConsole}, which spawns a
 *             new JVM off the pending JAR; {@link #finalizePendingUpdate} promotes it to the
 *             real name during that startup.</li>
 *       </ul></li>
 *   <li><b>"Update ECU" ({@code updateEcuItem})</b> — flashes the connected ECU when
 *       its firmware signature does not match the locally cached srec. Enabled by
 *       {@code MainFrame#checkFirmwareUpdate} after connection, based on
 *       {@code MainFrame#needsFirmwareUpdate} comparing the ECU's reported signature
 *       against the srec on disk. This action is about firmware-on-the-ECU, not about
 *       the console software itself; it delegates to the firmware update flow rather
 *       than to this class.</li>
 * </ul>
 *
 * <h3>5. "Check" vs. "Apply" are separate</h3>
 * The class deliberately splits availability check from the actual download+install:
 * <ul>
 *   <li>{@link #checkForUpdate} / {@link #isNewerAvailable} — read-only, network-only,
 *       safe to call from a background thread; checks server metadata without downloading
 *       or installing anything, whatever {@link #isAutoUpdateEnabled} says.</li>
 *   <li>{@link #runManualUpdate} — ignores the gate; used by the rusEFI Tuner window's Download
 *       button because reaching that button already implies explicit user intent.</li>
 *   <li>{@link #performUpdate} — the shared apply path used by both silent and manual.</li>
 * </ul>
 *
 * @see com.rusefi.core.ui.ProgressView
 * @see com.rusefi.AutoupdateProperty
 */
public class Autoupdate {
    private static final Logging log = getLogging(Autoupdate.class);
    private static final int AUTOUPDATE_VERSION = 20261111; // separate from rusEFIVersion#CONSOLE_VERSION
    // Resolve before unzipping can replace our own JAR. Installed launchers bypass
    // ConsoleExeFileLocator's default lookup, so it may not have loaded OsUtil (#10368).
    private static final boolean IS_WINDOWS = OsUtil.isWindows();
    private static final String userHomeSubDirectory = FileUtil.RUSEFI_SETTINGS_FOLDER + "updates" + File.separator;

    /**
     * Filename used to stage a downloaded rusefi_console.jar before it can replace the running one.
     * The new process launched by {@link #startUpdatedConsole()} finalizes the swap via
     * {@link #finalizePendingUpdate()}.
     */
    public static final String PENDING_CONSOLE_JAR = "rusefi_console_pending.jar";

    public enum UpdateOutcome {
        AVAILABLE,
        UPDATED,
        UP_TO_DATE,
        FAILED,
        SKIPPED
    }

    @FunctionalInterface
    interface UpdateChecker {
        boolean isAvailable(BundleInfo bundleInfo) throws Exception;
    }

    static class DownloadResult {
        final UpdateOutcome outcome;
        final Optional<DownloadedAutoupdateFileInfo> file;

        private DownloadResult(UpdateOutcome outcome, Optional<DownloadedAutoupdateFileInfo> file) {
            this.outcome = outcome;
            this.file = file;
        }

        static DownloadResult updated(DownloadedAutoupdateFileInfo file) {
            return new DownloadResult(UpdateOutcome.UPDATED, Optional.of(file));
        }

        static DownloadResult of(UpdateOutcome outcome) {
            return new DownloadResult(outcome, Optional.empty());
        }
    }

    @FunctionalInterface
    interface UpdateDownloader {
        DownloadResult download(BundleInfo bundleInfo) throws Exception;
    }

    @FunctionalInterface
    interface UpdateApplier {
        void apply(DownloadedAutoupdateFileInfo file) throws Exception;
    }

    private static final String TITLE = getTitle();

    private static String getTitle() {
        try {
            return ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties()) + " Bundle Updater " + AUTOUPDATE_VERSION;
        } catch (Throwable e) {
            log.error("Error", e);
            return "Title error: " + e;
        }
    }

    static {
        log.info("java=" + System.getProperty("java.version"));
    }

    public static void main(String[] args) {
        try {
            FileLogger.init();
            log.info("Version " + AUTOUPDATE_VERSION);
            log.info("Compiled " + rusEFIVersion.classBuildTimeString(Autoupdate.class));
            log.info("Current folder " + new File(".").getCanonicalPath());
            // toURI() rather than getPath(): the location is percent-encoded, so an installation
            // under "Program Files" used to be logged as `C:\Program%20Files\...` - see #6836
            log.info("Source " + new File(Autoupdate.class.getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI())
                .getCanonicalPath());
            autoupdate(args);
        } catch (Throwable e) {
            log.error("Autoupdate Error", e);
            String stackTrace = extracted(e);
            ErrorMessageHelper.showErrorDialog(stackTrace, "Autoupdate Error " + TITLE);
            System.exit(-1);
        }
    }

    private static String extracted(Throwable e) {
        StringBuilder sb = new StringBuilder(e.toString());
        for (StackTraceElement ste : e.getStackTrace()) {
            sb.append("\n\tat ");
            sb.append(ste);
        }
        return sb.toString();
    }

    /**
     * Effective auto-update gate: requires BOTH the per-user {@link AutoupdateProperty} preference
     * and the bundle-level {@code autoupdate_bundle} property. When this returns false the
     * launch-time silent update is skipped, so {@code MainFrame} offers the manual
     * "Update Software" path instead (#9775).
     */
    public static boolean isAutoUpdateEnabled() {
        boolean property = AutoupdateProperty.get();
        boolean autoupdate_bundle = ConnectionAndMeta.getBoolean("autoupdate_bundle");
        boolean result = isAutoUpdateEnabled(property, autoupdate_bundle);
        if (!result) {
            log.info("AutoupdateProperty=" + property);
            log.info("autoupdate_bundle=" + autoupdate_bundle);
        }
        return result;
    }

    static boolean isAutoUpdateEnabled(boolean userPreference, boolean bundleEnabled) {
        return userPreference && bundleEnabled;
    }

    // everything here assumes Windows. Sorry!
    private static void autoupdate(String[] args) {
        BundleInfo bundleInfo = BundleUtil.readBundleFullNameNotNull();
        if (BundleInfo.isUndefined(bundleInfo)) {
            log.error("ERROR: Autoupdate: unable to perform without bundleFullName");
            // #6564 the launcher is a GUI exe with no console attached, so without a dialog the user
            // double-clicks it and simply sees nothing happen
            if (!AutoupdateUtil.runHeadless) {
                ErrorMessageHelper.showErrorDialog(String.format(
                    "Unable to update: `%s` is missing or does not describe this bundle.\n"
                        + "It is expected next to rusefi_console.jar, in\n%s\n\n"
                        + "Please re-extract the bundle without moving or renaming files inside it.",
                    BundleUtil.BRANCH_REF_FILE,
                    System.getProperty("user.dir")
                ), "Autoupdate Error " + TITLE);
            }
            System.exit(-1);
        }

        @NotNull String firstArgument = args.length > 0 ? args[0] : "";

        final Optional<DownloadedAutoupdateFileInfo> downloadedAutoupdateFile;
        if (!isAutoUpdateEnabled()) {
            log.info("Autoupdate is disabled by property or configuration");
            downloadedAutoupdateFile = Optional.empty();
        } else {
            downloadedAutoupdateFile = downloadFreshZipFile(firstArgument, bundleInfo);
            downloadedAutoupdateFile.ifPresent(downloadedFile -> ObsoleteFilesArchiver.INSTANCE.archiveObsoleteFiles());
        }

        // Let's try to get console .exe-file name before we rewrite autoupdate .jar file:
        final String consoleExeFileName = new ConsoleExeFileLocator().getConsoleExeFileName();

        // java lazy class-loader would get broken if we replace rusefi_autoupdate.jar file
        // ATTENTION! To avoid `ClassNotFoundException` we need to load all necessary classes before unzipping
        // autoupdate archive
        unzipAutoUpdate(downloadedAutoupdateFile);
        prefetchLastConnectedBoardFirmware();
        startConsoleAsANewProcess(consoleExeFileName, args);
    }

    /**
     * The persisted last-board hint has no branch identity, so it cannot authorize
     * fetching branch-specific firmware safely.
     * <p>
     * No-op when: autoupdate is disabled, no board has ever connected, or this is a single-board
     * bundle whose own firmware is the last-connected board (already refreshed by the bundle update
     * above), or the persisted board has no branch identity.
     */
    private static void prefetchLastConnectedBoardFirmware() {
        try {
            if (!isAutoUpdateEnabled()) {
                return;
            }
            String lastBoard = ConnectedEcuTarget.readPersisted();
            if (lastBoard == null) {
                log.info("[universal_bundle] prefetch: no previously connected board recorded");
                return;
            }
            log.info("[universal_bundle] prefetch skipped for " + lastBoard + ": persisted board has no branch identity");
        } catch (Throwable e) {
            log.error("[universal_bundle] prefetch error: " + e);
        }
    }

    /**
     * Starts the console as a new process without exiting the current JVM.
     * Call this after {@link #runManualUpdate} reports a completed update so the freshly
     * downloaded rusefi_console.jar is picked up by the new process. UI callers start it before
     * closing through their normal guarded exit path, so tune saving and connection cleanup
     * still run, and keep their window open when this returns false.
     * <p>
     * Prefers a direct {@code java -jar} invocation (platform-independent) so that
     * {@code -DSKIP_ONE_INSTANCE_CHECK=true} can be passed as a JVM arg, preventing
     * the "already running" dialog that would otherwise appear before the old instance
     * releases its server socket. Falls back to the platform exe launcher when the
     * current JAR path cannot be resolved (e.g. running from an IDE class directory).
     *
     * @return true when a replacement process was started
     */
    public static boolean startUpdatedConsole() {
        String jarPath = getCurrentJarPath();
        if (jarPath != null) {
            String launchJar = getUpdatedConsoleJar(new File(jarPath)).getAbsolutePath();
            String javaExe = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
            log.info("startUpdatedConsole: launching " + launchJar);
            try {
                new ProcessBuilder(javaExe, "-DSKIP_ONE_INSTANCE_CHECK=true", "-jar", launchJar).start();
                return true;
            } catch (IOException e) {
                log.error("Direct relaunch failed, falling back to exe launcher: " + e);
            }
        }
        String consoleExeFileName = new ConsoleExeFileLocator().getConsoleExeFileName();
        return startConsoleAsANewProcess(consoleExeFileName, new String[0]);
    }

    /** The JAR a restart should run: the staged update, unless a newer one is already installed. */
    static File getUpdatedConsoleJar(File runningJar) {
        File consoleDirectory = runningJar.getParentFile();
        File pendingJar = new File(consoleDirectory, PENDING_CONSOLE_JAR);
        File installedJar = new File(consoleDirectory, "rusefi_console.jar");
        if (isStagedJarSuperseded(pendingJar, installedJar)) {
            return installedJar;
        }
        return pendingJar.exists() ? pendingJar : runningJar;
    }

    /**
     * An update made while running from {@value PENDING_CONSOLE_JAR} goes straight to rusefi_console.jar and
     * cannot delete the running file on Windows. That leftover is older than the installed JAR: running it
     * would let {@link #finalizePendingUpdate} downgrade the console.
     */
    private static boolean isStagedJarSuperseded(File pendingJar, File installedJar) {
        return pendingJar.isFile() && installedJar.isFile()
            && installedJar.lastModified() > pendingJar.lastModified();
    }

    /**
     * If the running JAR is {@value PENDING_CONSOLE_JAR}, copies it over {@code rusefi_console.jar}
     * to complete the update staged during the previous session, then deletes the pending file.
     * Call this early in startup, before any other code locks class files.
     */
    public static void finalizePendingUpdate() {
        String jarPath = getCurrentJarPath();
        if (jarPath == null) return;
        finalizePendingUpdate(new File(jarPath));
    }

    static void finalizePendingUpdate(File runningJar) {
        if (!runningJar.getName().equals(PENDING_CONSOLE_JAR)) return;

        File targetJar = new File(runningJar.getParentFile(), "rusefi_console.jar");
        log.info("finalizePendingUpdate: " + runningJar + " -> " + targetJar);
        // startUpdatedConsole() starts this process and then the previous JVM exits, but that
        // old JVM was running from rusefi_console.jar and may not have released its file lock yet
        // (on Windows the copy fails with "being used by another process"). Retry to wait it out -
        // giving up on the first failure leaves the pending JAR orphaned and old code running (#9727).
        IOException lastError = null;
        for (int attempt = 1; attempt <= 20; attempt++) {
            try {
                Files.copy(runningJar.toPath(), targetJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
                log.info("finalizePendingUpdate: console JAR replaced successfully on attempt " + attempt);
                lastError = null;
                break;
            } catch (IOException e) {
                lastError = e;
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (lastError != null) {
            // Keep the pending JAR so a later startup can still finalize the swap.
            log.error("finalizePendingUpdate: failed to replace console JAR: " + lastError);
            return;
        }
        // On Linux the pending file can be deleted even while open; on Windows this may fail silently.
        if (!runningJar.delete()) {
            log.info("finalizePendingUpdate: pending JAR will be cleaned up on next update");
        }
    }

    /**
     * Returns true when a staged console JAR is waiting next to the running console and has not
     * been applied yet. A process already running from the pending JAR has applied the update and
     * must not prompt again.
     */
    public static boolean hasPendingUpdate() {
        String jarPath = getCurrentJarPath();
        if (jarPath != null) {
            File runningJar = new File(jarPath);
            return hasPendingUpdate(runningJar.getParentFile(), runningJar.getName());
        }
        return hasPendingUpdate(new File(new File(".."), "console"), null);
    }

    static boolean hasPendingUpdate(File consoleDirectory, String runningJarName) {
        if (PENDING_CONSOLE_JAR.equals(runningJarName)) {
            return false;
        }
        File pendingJar = new File(consoleDirectory, PENDING_CONSOLE_JAR);
        if (!pendingJar.isFile() || pendingJar.length() == 0) {
            return false;
        }
        try (ZipFile jar = new ZipFile(pendingJar)) {
            if (jar.getEntry("com/rusefi/Launcher.class") == null) {
                return false;
            }
        } catch (IOException e) {
            log.info("hasPendingUpdate: ignoring invalid staged JAR " + pendingJar + ": " + e);
            return false;
        }
        // finalizePendingUpdate() copies the pending JAR over rusefi_console.jar but cannot delete it
        // on Windows, where the process is still running from it. An identical leftover is already
        // applied: remove it now that nothing runs from it, and do not ask for another restart.
        // The same goes for a leftover older than the installed JAR.
        File installedJar = new File(consoleDirectory, "rusefi_console.jar");
        if (isStagedJarSuperseded(pendingJar, installedJar) || hasSameContent(pendingJar, installedJar)) {
            if (!pendingJar.delete()) {
                log.info("hasPendingUpdate: could not delete applied staged JAR " + pendingJar);
            }
            return false;
        }
        return true;
    }

    static boolean hasSameContent(File first, File second) {
        if (!first.isFile() || !second.isFile() || first.length() != second.length()) {
            return false;
        }
        try (InputStream a = new BufferedInputStream(Files.newInputStream(first.toPath()));
             InputStream b = new BufferedInputStream(Files.newInputStream(second.toPath()))) {
            int value;
            do {
                value = a.read();
                if (value != b.read()) {
                    return false;
                }
            } while (value != -1);
            return true;
        } catch (IOException e) {
            log.info("hasSameContent: " + e);
            return false;
        }
    }

    /**
     * Writes the bundle's console JAR to where the next start picks it up, without touching the running JAR.
     */
    private static void extractConsoleJar(String zipFileName) throws IOException {
        // ../console/ relative to working dir (console/) is the console directory itself
        File consoleDirectory = new File(new File(".."), "console");
        String jarPath = getCurrentJarPath();
        String runningJarName = jarPath == null ? null : new File(jarPath).getName();
        extractConsoleJar(zipFileName, consoleJarZipEntry, getConsoleJarUpdateTarget(consoleDirectory, runningJarName));
    }

    /**
     * Normally the update is staged as {@value PENDING_CONSOLE_JAR}. A console already running from that file
     * leaves rusefi_console.jar unused, so the update is installed there; see {@link #isStagedJarSuperseded}.
     */
    static File getConsoleJarUpdateTarget(File consoleDirectory, String runningJarName) {
        return new File(consoleDirectory,
            PENDING_CONSOLE_JAR.equals(runningJarName) ? "rusefi_console.jar" : PENDING_CONSOLE_JAR);
    }

    /**
     * @throws IOException when the JAR is not in the bundle or cannot be written: the update did not happen
     */
    static void extractConsoleJar(String zipFileName, String entryName, File targetJar) throws IOException {
        log.info("extractConsoleJar: " + targetJar);
        // An interrupted write must not leave a truncated JAR under the real name.
        File temporaryJar = new File(targetJar.getPath() + ".tmp");
        try (ZipFile zip = new ZipFile(zipFileName)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw new FileNotFoundException(entryName + " not found in " + zipFileName);
            }
            Files.createDirectories(targetJar.getAbsoluteFile().getParentFile().toPath());
            try (InputStream in = zip.getInputStream(entry)) {
                Files.copy(in, temporaryJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(temporaryJar.toPath(), targetJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
            log.info("extractConsoleJar: done (" + targetJar.length() + " bytes)");
        } finally {
            Files.deleteIfExists(temporaryJar.toPath());
        }
    }

    /**
     * @return absolute path to the running JAR file, or {@code null} if running from a class directory.
     */
    public static String getCurrentJarPath() {
        try {
            URI location = Autoupdate.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            File file = new File(location);
            if (file.isFile() && file.getName().endsWith(".jar")) {
                return file.getAbsolutePath();
            }
            log.info("getCurrentJarPath: not a JAR (" + file + ")");
        } catch (Exception e) {
            log.error("getCurrentJarPath error: " + e);
        }
        return null;
    }

    private static File getInstalledConsoleJar() {
        String jarPath = getCurrentJarPath();
        if (jarPath == null) {
            return new File(new File(new File(".."), "console"), "rusefi_console.jar");
        }
        File runningJar = new File(jarPath);
        // finalizePendingUpdate() installs the staged JAR under this name
        return runningJar.getName().equals(PENDING_CONSOLE_JAR)
            ? new File(runningJar.getParentFile(), "rusefi_console.jar") : runningJar;
    }

    /**
     * Shared by the availability check and the download, so both agree on whether there is work to do.
     *
     * A downloaded bundle is not necessarily an installed one: replacing the console JAR can fail after
     * the download. The bundle's JAR must also be installed, or staged and waiting for a restart;
     * otherwise the update stays available so that it can be retried (#10892).
     */
    static boolean isBundleUpToDate(String localZipFileName, long serverSize, long serverLastModified,
                                    File installedConsoleJar) {
        return AutoupdateUtil.hasExistingFile(localZipFileName, serverSize, serverLastModified)
            && isConsoleJarInstalledOrStaged(localZipFileName, installedConsoleJar);
    }

    private static boolean isConsoleJarInstalledOrStaged(String localZipFileName, File installedConsoleJar) {
        if (!installedConsoleJar.isFile()) {
            // Running from an IDE class directory: there is no installed console to compare.
            return true;
        }
        try (ZipFile bundle = new ZipFile(localZipFileName)) {
            // Not consoleJarZipEntry: that name is derived from the running JAR, which can be PENDING_CONSOLE_JAR.
            String entryName = "console/" + installedConsoleJar.getName();
            ZipEntry bundledJar = bundle.getEntry(entryName);
            if (bundledJar == null) {
                log.info("isBundleUpToDate: no " + entryName + " in " + localZipFileName);
                return true;
            }
            File stagedJar = new File(installedConsoleJar.getParentFile(), PENDING_CONSOLE_JAR);
            if (FileUtil.contentsEqual(bundle, bundledJar, installedConsoleJar)
                || FileUtil.contentsEqual(bundle, bundledJar, stagedJar)) {
                return true;
            }
            log.info("isBundleUpToDate: " + installedConsoleJar + " differs from the downloaded bundle, update is needed");
        } catch (IOException e) {
            log.error("isBundleUpToDate: cannot compare the installed console with the bundle: " + e);
        }
        return false;
    }

    private static boolean isNewerAvailable(BundleInfo bundleInfo) throws IOException {
        String branchUrl = BundleInfoStrategy.getDownloadUrl(bundleInfo, PropertiesHolder.getBaseUrl(), BundleInfo::getBranchName);
        boolean isObfuscated = FindFileHelper.isObfuscated();
        String suffix = isObfuscated ? "_obfuscated_public" : "";
        String folderName = bundleInfo.getTarget() + "_" + bundleInfo.getBranchName();
        String localFolder = userHomeSubDirectory + folderName + File.separator;
        new File(localFolder).mkdirs();
        String fileName = ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties()) + "_bundle_" + bundleInfo.getTarget() + suffix + "_autoupdate" + ".zip";
        String localZipFileName = localFolder + fileName;
        ConnectionAndMeta connectionAndMeta = new ConnectionAndMeta(fileName).invoke(branchUrl);
        log.info("isNewerAvailable: local=" + localZipFileName);
        log.info("isNewerAvailable: server size=" + connectionAndMeta.getCompleteFileSize() + " modified=" + new Date(connectionAndMeta.getLastModified()));
        File localFile = new File(localZipFileName);
        log.info("isNewerAvailable: local  size=" + localFile.length() + " modified=" + new Date(localFile.lastModified()));
        boolean upToDate = isBundleUpToDate(localZipFileName, connectionAndMeta.getCompleteFileSize(),
            connectionAndMeta.getLastModified(), getInstalledConsoleJar());
        if (upToDate) {
            log.info("isNewerAvailable: update NOT needed (already up to date)");
            return false;
        }
        log.info("isNewerAvailable: update IS available");
        return true;
    }

    /**
     * Checks for an application update without downloading or installing it. The check runs even
     * when {@link #isAutoUpdateEnabled} is false, since it only reads server metadata; callers use
     * that setting to decide how prominently to offer the update (#9775).
     *
     * @return {@link UpdateOutcome#AVAILABLE} when newer server metadata is present
     */
    public static UpdateOutcome checkForUpdate() {
        if (hasPendingUpdate()) {
            log.info("checkForUpdate: staged update is waiting for restart");
            return UpdateOutcome.UPDATED;
        }
        try {
            log.info("checkForUpdate: starting");
            BundleInfo bundleInfo = BundleUtil.readBundleFullNameNotNull();
            log.info("checkForUpdate: bundle=" + bundleInfo);
            if (BundleInfo.isUndefined(bundleInfo)) {
                log.info("checkForUpdate: no bundle info, skipping");
                return UpdateOutcome.SKIPPED;
            }
            return checkForUpdate(bundleInfo, Autoupdate::isNewerAvailable);
        } catch (Throwable e) {
            log.error("checkForUpdate error: " + e);
            return UpdateOutcome.FAILED;
        }
    }

    static UpdateOutcome checkForUpdate(BundleInfo bundleInfo, UpdateChecker checker) {
        try {
            return checker.isAvailable(bundleInfo) ? UpdateOutcome.AVAILABLE : UpdateOutcome.UP_TO_DATE;
        } catch (Throwable e) {
            log.error("checkForUpdate failed", e);
            return UpdateOutcome.FAILED;
        }
    }

    /**
     * Performs a bundle update regardless of the AutoupdateProperty setting.
     * Intended for the "Update Software" menu item when auto-update is disabled.
     */
    public static void runManualUpdate(Consumer<UpdateOutcome> onComplete) {
        try {
            log.info("runManualUpdate: starting");
            BundleInfo bundleInfo = BundleUtil.readBundleFullNameNotNull();
            log.info("runManualUpdate: bundle=" + bundleInfo);
            if (BundleInfo.isUndefined(bundleInfo)) {
                log.info("runManualUpdate: no bundle info, skipping");
                onComplete.accept(UpdateOutcome.SKIPPED);
                return;
            }
            UpdateOutcome outcome = performUpdate(bundleInfo);
            onComplete.accept(outcome);
        } catch (Throwable e) {
            log.error("runManualUpdate error: " + e);
            onComplete.accept(UpdateOutcome.FAILED);
        }
    }

    private static UpdateOutcome performUpdate(BundleInfo bundleInfo) {
        return performUpdate(bundleInfo, Autoupdate::doDownloadDetailed, Autoupdate::applyUpdate);
    }

    static UpdateOutcome performUpdate(BundleInfo bundleInfo, UpdateDownloader downloader, UpdateApplier applier) {
        log.info("performUpdate: checking for update...");
        try {
            DownloadResult downloaded = downloader.download(bundleInfo);
            if (downloaded.outcome != UpdateOutcome.UPDATED) {
                log.info("performUpdate: " + downloaded.outcome);
                return downloaded.outcome;
            }
            if (!downloaded.file.isPresent()) {
                log.error("performUpdate: downloaded update has no file");
                return UpdateOutcome.FAILED;
            }
            log.info("performUpdate: update downloaded, applying...");
            applier.apply(downloaded.file.get());
            return UpdateOutcome.UPDATED;
        } catch (Throwable e) {
            log.error("performUpdate failed", e);
            return UpdateOutcome.FAILED;
        }
    }

    private static void applyUpdate(DownloadedAutoupdateFileInfo file) throws IOException {
        ObsoleteFilesArchiver.INSTANCE.archiveObsoleteFiles();
        findSrecFile(false);
        // Unzip everything except the console JAR (cannot replace a running JAR).
        FileUtil.unzip(file.zipFileName, new File(".."), isConsoleJar.negate());
        final String srecFile = findSrecFile();
        final String firmwareFile = findFirmwareFile();
        new File(srecFile == null ? firmwareFile : srecFile).setLastModified(file.lastModified);
        tryInstallTsPlugin();
        // Last, and it throws: without the new console JAR the update must not be reported as done.
        extractConsoleJar(file.zipFileName);
    }

    private static Optional<DownloadedAutoupdateFileInfo> downloadFreshZipFile(String firstArgument, BundleInfo bundleInfo) {
        Optional<DownloadedAutoupdateFileInfo> downloadedAutoupdateFile;
        if (firstArgument.equalsIgnoreCase("release")) {
            // this branch needs progress for custom boards!
            log.info("Release update requested");
            downloadedAutoupdateFile = downloadAutoupdateZipFile(
                bundleInfo,
                ConnectionAndMeta.BASE_URL_RELEASE, FindFileHelper.isObfuscated());
        } else {
            downloadedAutoupdateFile = doDownload(bundleInfo);
        }
        return downloadedAutoupdateFile;
    }

    private static void unzipAutoUpdate(Optional<DownloadedAutoupdateFileInfo> downloadedAutoupdateFile) {
        log.info("unzipAutoUpdate " + downloadedAutoupdateFile);
        // todo: we still have technical debt here! https://github.com/rusefi/rusefi/issues/7971
        downloadedAutoupdateFile.ifPresent(Autoupdate::unzipFreshConsole);
        downloadedAutoupdateFile.ifPresent(autoupdateFile -> {
            findSrecFile(false); // move all current copies into older fw folder
            try {
                String pathname = "..";
                log.info("unzipping everything else into " + pathname);
                // We've already prepared class loader, so now we can unzip rusefi_autoupdate.jar and other files
                // except already unzipped rusefi_console.jar (see #6777):
                FileUtil.unzip(autoupdateFile.zipFileName, new File(pathname), isConsoleJar.negate());
                final String srecFile = findSrecFile();
                final String firmwareFile = findFirmwareFile();
                new File(srecFile == null ? firmwareFile : srecFile)
                    .setLastModified(autoupdateFile.lastModified);

                tryInstallTsPlugin();
            } catch (IOException e) {
                log.error("Error unzipping autoupdate from bundle: " + e);
                if (!AutoupdateUtil.runHeadless) {
                    ErrorMessageHelper.showErrorDialog("Error unzipping autoupdate from bundle: " + e, "Error");
                }
            }
        });
    }

    private static void tryInstallTsPlugin() {
        try {
            TsPluginInstaller.installTsPlugin();
        } catch (NoClassDefFoundError e) {
            log.warn("Error installTsPlugin: " + e);
        }
    }

    private static void unzipFreshConsole(DownloadedAutoupdateFileInfo autoupdateFile) {
        log.info("unzipFreshConsole " + autoupdateFile.zipFileName + " only " + consoleJarZipEntry);
        unzipFreshConsole(autoupdateFile.zipFileName, new File(".."), isConsoleJar, message -> {
            if (!AutoupdateUtil.runHeadless) {
                ErrorMessageHelper.showErrorDialog(message, "Error");
            }
        });
    }

    static void unzipFreshConsole(String zipFileName, File installation, Predicate<ZipEntry> consoleJar,
                                  Consumer<String> showError) {
        try {
            // We cannot unzip rusefi_autoupdate.jar file because we need the old one to prepare class loader below
            // (otherwise we get `ZipFile invalid LOC header (bad signature)` exception, see #6777). So now we unzip
            // only rusefi_console.jar:
            FileUtil.unzip(zipFileName, installation, consoleJar);
        } catch (IOException e) {
            log.error("Error unzipping bundle without autoupdate: " + e);
            showError.accept("Error unzipping bundle without autoupdate: " + e);
        }
    }

    private static final String consoleJarZipEntry = resolveConsoleJarZipEntry();

    private static String resolveConsoleJarZipEntry() {
        try {
            return String.format("console/%s", ConnectionAndMeta.getRusEfiConsoleJarName());
        } catch (Exception e) {
            // JarFileUtil cannot parse the running JAR filename (e.g. when loaded inside the shadow console JAR).
            // Fall back to the well-known default name
            log.info("resolveConsoleJarZipEntry fallback: " + e);
            return "console/rusefi_console.jar";
        }
    }

    private static final Predicate<ZipEntry> isConsoleJar = zipEntry -> consoleJarZipEntry.equals(zipEntry.getName());

    private static Optional<DownloadedAutoupdateFileInfo> doDownload(final BundleInfo bundleInfo) {
        return doDownloadDetailed(bundleInfo).file;
    }

    private static DownloadResult doDownloadDetailed(final BundleInfo bundleInfo) {
        String branchUrl = BundleInfoStrategy.getDownloadUrl(bundleInfo, PropertiesHolder.getBaseUrl(), BundleInfoStrategy::selectBranchName);
        return downloadAutoupdateZipFileDetailed(bundleInfo, branchUrl, FindFileHelper.isObfuscated());
    }

    /**
     * when a universal bundle is connected to an ECU whose board
     * differs from the one this bundle shipped with, fetch that board's firmware on demand by downloading
     * its autoupdate zip from the build server and unpacking the firmware artifacts
     * (rusefi.bin / *_update.srec / openblt.bin) next to the console, where the existing DFU/OpenBLT
     * flashers look for them. Because the target is derived from the connected ECU's signature, the
     * staged firmware always matches the ECU.
     *
     * @param ecuTarget bundle target reported by the connected ECU (its signature's bundle target)
     * @return true if firmware for {@code ecuTarget} is present locally afterwards
     */
    public static boolean ensureFirmwareForTarget(String ecuTarget,
                                                  ConnectionAndMeta.DownloadProgressListener progressListener,
                                                  Consumer<String> logger) {
        if (ecuTarget == null || ecuTarget.trim().isEmpty()) {
            log.error("[universal_bundle] ensureFirmwareForTarget: no ECU target");
            return false;
        }
        BundleInfo local = BundleUtil.readBundleFullNameNotNull();
        String localTarget = local.getTarget();
        if (localTarget != null && localTarget.equalsIgnoreCase(ecuTarget)) {
            // the connected ECU is this bundle's own board - firmware already shipped locally
            return true;
        }
        String branchName = BundleInfo.isUndefined(local) ? "master" : local.getBranchName();
        BundleInfo wanted = new BundleInfo(branchName, null, ecuTarget);
        String baseUrl = BundleInfoStrategy.getDownloadUrl(wanted, PropertiesHolder.getBaseUrl(), BundleInfo::getBranchName);
        String zip = downloadZipForTargetContinuous(wanted, baseUrl, progressListener, logger);
        if (zip == null) {
            return false;
        }
        try {
            findSrecFile(false); // move firmware of the previously-selected board into older-fw
            log.info("[universal_bundle] ensureFirmwareForTarget: unpacking firmware for " + ecuTarget + " from " + zip);
            FileUtil.unzip(zip, new File(".."), isFirmwareArtifact);
            return true;
        } catch (IOException e) {
            log.error("[universal_bundle] ensureFirmwareForTarget: unzip failed: " + e);
            return false;
        }
    }

    /**
     * Like the firmware half of {@link #downloadAutoupdateZipFile} but returns the local zip path even
     * when the cached copy is already up to date (we still need to unpack it for the selected board).
     *
     * @return local zip path, or null on error
     */
    public static String downloadZipForTarget(BundleInfo info, String baseUrl,
                                              ConnectionAndMeta.DownloadProgressListener progressListener,
                                              Consumer<String> logger) {
        return downloadZipForTargetContinuous(info, baseUrl, progressListener, logger);
    }

    private static String downloadZipForTargetContinuous(BundleInfo info, String baseUrl,
            ConnectionAndMeta.DownloadProgressListener progressListener, Consumer<String> logger) {
        String zip = downloadZipForTarget(info, baseUrl, progressRange(progressListener, 0, 50), logger, false);
        if (zip == null) {
            zip = downloadZipForTarget(info, baseUrl, progressRange(progressListener, 50, 50), logger, true);
        }
        return zip;
    }

    private static String downloadZipForTarget(BundleInfo info, String baseUrl,
                                               ConnectionAndMeta.DownloadProgressListener progressListener,
                                               Consumer<String> logger, boolean obfuscated) {
        try {
            String suffix = obfuscated ? "_obfuscated_public" : "";
            String folderName = info.getTarget() + "_" + info.getBranchName();
            String localFolder = userHomeSubDirectory + folderName + File.separator;
            new File(localFolder).mkdirs();
            String fileName = ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties())
                + "_bundle_" + info.getTarget() + suffix + "_autoupdate.zip";
            String localZipFileName = localFolder + fileName;
            ConnectionAndMeta connectionAndMeta = new ConnectionAndMeta(fileName).invoke(baseUrl);
            long lastModified = connectionAndMeta.getLastModified();
            if (AutoupdateUtil.hasExistingFile(localZipFileName, connectionAndMeta.getCompleteFileSize(), lastModified)) {
                log.info("[universal_bundle] downloadZipForTarget: reusing cached " + localZipFileName);
                logger.accept("Using cached firmware download for " + info.getTarget());
            } else {
                logger.accept("[universal_bundle] Downloading firmware for " + info.getTarget()
                    + (obfuscated ? " (obfuscated)" : "")
                    + " (" + (connectionAndMeta.getCompleteFileSize() / 1024) + " KB)...");
                // Route progress through the caller's callbacks (the reflash progress bar) instead of
                // popping up a separate download dialog - #9714 makes it an inline step.
                ConnectionAndMeta.downloadFile(localZipFileName, connectionAndMeta, progressListener);
                new File(localZipFileName).setLastModified(lastModified);
                logger.accept("[universal_bundle] Firmware download complete");
            }
            return localZipFileName;
        } catch (IOException e) {
            // Expected when this variant does not exist on the server (e.g. public miss -> try obfuscated).
            log.info("[universal_bundle] downloadZipForTarget (" + (obfuscated ? "obfuscated" : "public")
                + ") not available for " + info.getTarget() + ": " + e);
            return null;
        }
    }

    private static ConnectionAndMeta.DownloadProgressListener progressRange(
            ConnectionAndMeta.DownloadProgressListener progress, int start, int width) {
        return percent -> progress.onPercentage(start + width * Math.max(0, Math.min(100, percent)) / 100);
    }

    public static FirmwareArtifacts downloadFirmware(FirmwareRollbackResolver.Build build,
                                                      ConnectionAndMeta.DownloadProgressListener progress,
                                                      Consumer<String> logger) {
        Path ltsRoot = Paths.get(userHomeSubDirectory, "lts");
        return downloadFirmware(build, progress, logger, ltsRoot, Autoupdate::downloadFirmwareZip);
    }

    @FunctionalInterface
    interface FirmwareZipDownloader {
        Path download(FirmwareRollbackResolver.Build build, Path destination, boolean obfuscated,
                      ConnectionAndMeta.DownloadProgressListener progress, Consumer<String> logger) throws IOException;
    }

    static synchronized FirmwareArtifacts downloadFirmware(FirmwareRollbackResolver.Build build,
                                               ConnectionAndMeta.DownloadProgressListener progress,
                                               Consumer<String> logger,
                                               Path ltsRoot,
                                               FirmwareZipDownloader downloader) {
        try {
            Path destination = ltsRoot.resolve(build.getBoard())
                .resolve(build.getBranch())
                .resolve(build.getSha())
                .toAbsolutePath();
            Files.createDirectories(destination);

            Path zip = downloader.download(build, destination, false, progressRange(progress, 0, 50), logger);
            if (zip == null) {
                zip = downloader.download(build, destination, true, progressRange(progress, 50, 50), logger);
            }
            if (zip == null) {
                String message = "Firmware build " + build.getSha() + " is unavailable.";
                logger.accept(message);
                return FirmwareArtifacts.candidateUnavailable(message);
            }

            BundleInfo wanted = new BundleInfo(build.getBranch(), null, build.getBoard());
            FirmwareArtifacts artifacts = extractBranchFirmware(zip, destination, wanted);
            if (!artifacts.getSrecPath().isPresent() && !artifacts.getBinPath().isPresent()) {
                String message = "Firmware build " + build.getSha()
                    + " did not contain a usable firmware file. Please retry.";
                logger.accept(message);
                return FirmwareArtifacts.candidateUnavailable(message);
            }
            return artifacts;
        } catch (IOException e) {
            log.error("Firmware download failed for " + build.getSha() + ": " + e);
            String message = firmwareFailureMessage(e, "The requested firmware build is not available.",
                "The firmware download could not be read or saved. Check available disk space and retry.");
            logger.accept(message);
            return FirmwareArtifacts.failed(message);
        }
    }

    @FunctionalInterface
    interface BranchFirmwareZipDownloader {
        Path download(BundleInfo wanted, Path destination, boolean obfuscated,
                      ConnectionAndMeta.DownloadProgressListener progress, Consumer<String> logger) throws IOException;
    }

    public static FirmwareArtifacts downloadFirmwareForBranch(BundleInfo wanted,
            ConnectionAndMeta.DownloadProgressListener progress, Consumer<String> logger) {
        Path cache = Paths.get(userHomeSubDirectory, "branch-firmware");
        return downloadFirmwareForBranch(wanted, progress, logger, cache, Autoupdate::downloadBranchFirmwareZip);
    }

    static synchronized FirmwareArtifacts downloadFirmwareForBranch(BundleInfo wanted,
            ConnectionAndMeta.DownloadProgressListener progress, Consumer<String> logger,
            Path cacheRoot, BranchFirmwareZipDownloader downloader) {
        try {
            String branch = FirmwareBranch.normalize(wanted.getBranchName());
            if (!FirmwareBranch.isSameBranch(branch, branch) || wanted.getTarget().trim().isEmpty()
                || !wanted.getTarget().matches("[A-Za-z0-9_-]+")) {
                return FirmwareArtifacts.empty();
            }
            BundleInfo normalized = new BundleInfo(branch, null, wanted.getTarget());
            Path destination = cacheRoot.resolve(wanted.getTarget()).resolve(branch).toAbsolutePath().normalize();
            Files.createDirectories(destination);
            Path zip = downloader.download(normalized, destination, false, progressRange(progress, 0, 50), logger);
            if (zip == null) {
                zip = downloader.download(normalized, destination, true, progressRange(progress, 50, 50), logger);
            }
            if (zip == null) {
                String message = "Firmware for " + wanted.getTarget() + " on branch " + branch
                    + " is not available.";
                logger.accept(message);
                return FirmwareArtifacts.candidateUnavailable(message);
            }
            FirmwareArtifacts artifacts = extractBranchFirmware(zip, destination, normalized);
            if (!artifacts.getSrecPath().isPresent() && !artifacts.getBinPath().isPresent()) {
                String message = "The firmware download did not contain a usable firmware file. Please retry.";
                logger.accept(message);
                return FirmwareArtifacts.candidateUnavailable(message);
            }
            return artifacts;
        } catch (Exception e) {
            log.error("Branch firmware download failed", e);
            String message = firmwareFailureMessage(e,
                "Firmware for " + wanted.getTarget() + " is not available.",
                "The firmware download could not be read or saved. Check available disk space and retry.");
            logger.accept(message);
            return FirmwareArtifacts.failed(message);
        }
    }

    private static String firmwareFailureMessage(Exception failure, String notFoundMessage, String fallbackMessage) {
        return firmwareFailureMessage(failure, notFoundMessage, fallbackMessage, false);
    }

    public static String firmwareCatalogFailureMessage(Exception failure, String notFoundMessage, String fallbackMessage) {
        return firmwareFailureMessage(failure, notFoundMessage, fallbackMessage, true);
    }

    private static String firmwareFailureMessage(Exception failure, String notFoundMessage, String fallbackMessage,
                                                 boolean catalog) {
        if (isNetworkFailure(failure)) {
            return "Couldn't reach the firmware download server. Check your connection and retry.";
        }
        if (failure instanceof FirmwareHttpException) {
            int status = ((FirmwareHttpException) failure).getStatusCode();
            if (status == 404) {
                return notFoundMessage;
            }
            String resource = catalog ? "history" : "download";
            String server = "firmware " + resource + " server";
            if (status >= 500) {
                return "The " + server + " is temporarily unavailable. Please retry later.";
            }
            if (status == 401 || status == 403) {
                return "Access to firmware " + resource + " was denied. Check your access and retry.";
            }
            return "The " + server + " returned HTTP " + status + ". Please retry.";
        }
        if (!catalog && hasCause(failure, ZipException.class)) {
            return "The downloaded firmware archive is invalid or incomplete. Download it again.";
        }
        if (hasCause(failure, FirmwareArchiveValidationException.class)) {
            return "The downloaded firmware archive failed validation. Download it again.";
        }
        return fallbackMessage;
    }

    private static boolean isNetworkFailure(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnknownHostException || cause instanceof SocketTimeoutException
                || cause instanceof ConnectException || cause instanceof NoRouteToHostException
                || cause instanceof SocketException || cause instanceof javax.net.ssl.SSLException) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCause(Exception failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    public static final class FirmwareHttpException extends IOException {
        private final int statusCode;

        public FirmwareHttpException(int statusCode) {
            super("Firmware server returned HTTP " + statusCode);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }
    }

    static boolean checkFirmwareArchiveResponse(int responseCode) throws IOException {
        if (responseCode == 404) {
            return false;
        }
        if (responseCode < 200 || responseCode >= 300) {
            throw new FirmwareHttpException(responseCode);
        }
        return true;
    }

    private static final class FirmwareArchiveValidationException extends IOException {
        private FirmwareArchiveValidationException(String detail, Throwable cause) {
            super(detail, cause);
        }

        private FirmwareArchiveValidationException(String detail) {
            super(detail);
        }
    }

    private static Path downloadBranchFirmwareZip(BundleInfo wanted, Path destination, boolean obfuscated,
            ConnectionAndMeta.DownloadProgressListener progress, Consumer<String> logger) throws IOException {
        String branchUrl = getBranchFirmwareBaseUrl(wanted, PropertiesHolder.getBaseUrl());
        String name = getBranchFirmwareZipName(wanted, obfuscated);
        Path zip = destination.resolve(name);
        ConnectionAndMeta metadata = null;
        try {
            metadata = new ConnectionAndMeta(name).invoke(branchUrl);
            if (!checkFirmwareArchiveResponse(metadata.getResponseCode())) {
                return null;
            }
            if (!AutoupdateUtil.hasExistingFile(zip.toString(), metadata.getCompleteFileSize(), metadata.getLastModified())) {
                logger.accept("Downloading firmware for " + wanted.getTarget());
                Path temporary = zip.resolveSibling(zip.getFileName() + ".part-" + UUID.randomUUID());
                try {
                    ConnectionAndMeta.downloadFile(temporary.toString(), metadata, progress);
                    try {
                        Files.move(temporary, zip, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException atomicMoveUnsupported) {
                        Files.move(temporary, zip, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
            return zip;
        } catch (IOException e) {
            log.info("Branch firmware download failed: " + e);
            throw e;
        } finally {
            if (metadata != null && metadata.getHttpConnection() != null) {
                metadata.getHttpConnection().disconnect();
            }
        }
    }

    @FunctionalInterface
    interface FirmwareMetadataReader {
        FirmwareZipMetadata read(String baseUrl, String zipName) throws IOException;
    }

    static final class FirmwareZipMetadata {
        final int responseCode;
        final String contentType;
        final long lastModified;

        FirmwareZipMetadata(int responseCode, String contentType, long lastModified) {
            this.responseCode = responseCode;
            this.contentType = contentType;
            this.lastModified = lastModified;
        }
    }

    public enum DevFirmwareMetadataFailure {
        DOWNLOAD_NOT_FOUND,
        NO_PUBLICATION_DATE,
        INVALID_SERVER_RESPONSE,
        CONNECTION_FAILED,
        SERVER_UNAVAILABLE,
        ACCESS_DENIED
    }

    public static final class DevFirmwareMetadataException extends IOException {
        private final DevFirmwareMetadataFailure failure;

        DevFirmwareMetadataException(DevFirmwareMetadataFailure failure, String message, Throwable cause) {
            super(message, cause);
            this.failure = failure;
        }

        DevFirmwareMetadataException(DevFirmwareMetadataFailure failure, String message) {
            this(failure, message, null);
        }

        public DevFirmwareMetadataFailure getFailure() {
            return failure;
        }
    }

    /** Reads the same per-board Dev ZIP metadata as the updater, without opening its response body. */
    public static long getDevFirmwareLastModified(String board, String branch) throws IOException {
        return getDevFirmwareLastModified(board, branch, PropertiesHolder.getBaseUrl(), Autoupdate::readZipMetadata);
    }

    static long getDevFirmwareLastModified(String board, String branch, String rootUrl,
                                           FirmwareMetadataReader reader) throws IOException {
        String normalizedBranch = FirmwareBranch.normalize(branch);
        if (!FirmwareBranch.isSameBranch(normalizedBranch, BundleInfo.DEVELOPMENT)
            || board == null || !board.matches("[A-Za-z0-9_-]+")) {
            throw new IOException("Unsupported Dev firmware target");
        }
        BundleInfo wanted = new BundleInfo(normalizedBranch, null, board);
        String baseUrl = getBranchFirmwareBaseUrl(wanted, rootUrl);
        for (boolean obfuscated : new boolean[]{false, true}) {
            FirmwareZipMetadata metadata;
            try {
                metadata = reader.read(baseUrl, getBranchFirmwareZipName(wanted, obfuscated));
            } catch (IOException e) {
                throw new DevFirmwareMetadataException(DevFirmwareMetadataFailure.CONNECTION_FAILED,
                    "Could not read Dev firmware metadata: " + e.getMessage(), e);
            }
            if (metadata.responseCode == 404) {
                if (!obfuscated) {
                    continue;
                }
                break;
            }
            if (metadata.responseCode < 200 || metadata.responseCode >= 300) {
                DevFirmwareMetadataFailure failure = metadata.responseCode >= 500
                    ? DevFirmwareMetadataFailure.SERVER_UNAVAILABLE
                    : metadata.responseCode == 401 || metadata.responseCode == 403
                        ? DevFirmwareMetadataFailure.ACCESS_DENIED
                        : DevFirmwareMetadataFailure.INVALID_SERVER_RESPONSE;
                throw new DevFirmwareMetadataException(failure,
                    "Dev firmware metadata unavailable (HTTP " + metadata.responseCode + ")");
            }
            if (!isFirmwareZipContentType(metadata.contentType)) {
                throw new DevFirmwareMetadataException(DevFirmwareMetadataFailure.INVALID_SERVER_RESPONSE,
                    "Unexpected Dev firmware content type: " + metadata.contentType);
            }
            if (metadata.lastModified <= 0) {
                throw new DevFirmwareMetadataException(DevFirmwareMetadataFailure.NO_PUBLICATION_DATE,
                    "Dev firmware Last-Modified metadata is unavailable");
            }
            return metadata.lastModified;
        }
        throw new DevFirmwareMetadataException(DevFirmwareMetadataFailure.DOWNLOAD_NOT_FOUND,
            "No Dev firmware download was found for " + board);
    }

    private static boolean isFirmwareZipContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String mediaType = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return "application/zip".equals(mediaType)
            || "application/octet-stream".equals(mediaType)
            || "application/x-zip-compressed".equals(mediaType);
    }

    private static FirmwareZipMetadata readZipMetadata(String baseUrl, String zipName) throws IOException {
        ConnectionAndMeta metadata = new ConnectionAndMeta(zipName).invokeMetadata(baseUrl);
        try {
            return new FirmwareZipMetadata(metadata.getResponseCode(), metadata.getContentType(), metadata.getLastModified());
        } finally {
            metadata.getHttpConnection().disconnect();
        }
    }

    private static String getBranchFirmwareBaseUrl(BundleInfo wanted, String rootUrl) {
        return BundleInfoStrategy.getDownloadUrl(wanted, rootUrl, ignored -> wanted.getBranchName());
    }

    private static String getBranchFirmwareZipName(BundleInfo wanted, boolean obfuscated) {
        String suffix = obfuscated ? "_obfuscated_public" : "";
        return ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties()) + "_bundle_"
            + wanted.getTarget() + suffix + "_autoupdate.zip";
    }

    private static FirmwareArtifacts extractBranchFirmware(Path zip, Path destination, BundleInfo wanted) throws IOException {
        destination = destination.resolve(zipDigest(zip));
        Files.createDirectories(destination);
        String release = null;
        String platform = null;
        boolean metadataSeen = false;
        String srec = null;
        String bin = null;
        String firmwareSignature = null;
        boolean boardIniSeen = false;
        try (ZipInputStream input = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                String name = entry.getName();
                Path relative;
                try {
                    relative = Paths.get(name);
                } catch (InvalidPathException e) {
                    throw new FirmwareArchiveValidationException("Invalid ZIP entry path: " + name, e);
                }
                if (relative.isAbsolute() || name.startsWith("/") || name.startsWith("\\")
                    || name.matches("^[A-Za-z]:.*") || name.contains("\\")
                    || relative.normalize().startsWith("..")) {
                    throw new FirmwareArchiveValidationException("Unsafe ZIP entry: " + name);
                }
                if ("console/release.txt".equals(name)) {
                    if (metadataSeen) {
                        throw new FirmwareArchiveValidationException("Duplicate release metadata");
                    }
                    metadataSeen = true;
                    Properties properties = new Properties();
                    try {
                        properties.load(input);
                    } catch (IllegalArgumentException e) {
                        throw new FirmwareArchiveValidationException("Malformed release metadata", e);
                    }
                    release = properties.getProperty("release");
                    platform = properties.getProperty("platform");
                    continue;
                }
                if (!entry.isDirectory() && !name.contains("/")
                    && name.equalsIgnoreCase("rusefi_" + wanted.getTarget() + ".ini")) {
                    String candidate = readBoardIniSignature(input, wanted);
                    if (boardIniSeen) {
                        firmwareSignature = null;
                    } else {
                        firmwareSignature = candidate;
                    }
                    boardIniSeen = true;
                    continue;
                }
                if (entry.isDirectory() || name.contains("/")) {
                    continue;
                }
                String lower = name.toLowerCase();
                if (lower.endsWith(".srec") && !lower.contains("openblt")) {
                    if (srec != null) {
                        throw new FirmwareArchiveValidationException("Multiple SREC candidates");
                    }
                    srec = name;
                } else if (isDfuBin(lower) && !lower.contains("openblt")) {
                    if (bin != null) {
                        throw new FirmwareArchiveValidationException("Multiple BIN candidates");
                    }
                    bin = name;
                }
            }
        }
        if (release == null || platform == null || !wanted.getTarget().equalsIgnoreCase(platform)
            || !FirmwareBranch.normalize(wanted.getBranchName()).equals(FirmwareBranch.normalize(release))) {
            return FirmwareArtifacts.empty();
        }
        if (srec != null) {
            com.rusefi.core.RusEfiSignature signature = SignatureHelper.parseSrec(srec);
            if (!isArtifactIdentityValid(signature, wanted, true)) {
                return FirmwareArtifacts.empty();
            }
        }
        if (bin != null && !"rusefi.bin".equalsIgnoreCase(bin)) {
            com.rusefi.core.RusEfiSignature signature = SignatureHelper.parseSrec(
                bin.substring(0, bin.length() - 4) + ".srec");
            if (!isArtifactIdentityValid(signature, wanted, false)) {
                return FirmwareArtifacts.empty();
            }
        }
        String srecPath = copyZipEntry(zip, destination, srec);
        String binPath = copyZipEntry(zip, destination, bin);
        if (srecPath == null && binPath == null) {
            return FirmwareArtifacts.empty();
        }
        return new FirmwareArtifacts(srecPath, binPath, wanted, firmwareSignature);
    }

    private static String readBoardIniSignature(InputStream input, BundleInfo wanted) throws IOException {
        final int maxIniBytes = 4 * 1024 * 1024;
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > maxIniBytes) {
                return null;
            }
            contents.write(buffer, 0, count);
        }

        String text = new String(contents.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        String section = "";
        Set<String> signatures = new HashSet<>();
        boolean malformed = false;
        try (BufferedReader reader = new BufferedReader(new StringReader(text))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    section = trimmed.substring(1, trimmed.length() - 1).trim();
                } else if ("MegaTune".equalsIgnoreCase(section) || "TunerStudio".equalsIgnoreCase(section)) {
                    try {
                        String[] tokens = IniTokenUtil.splitTokens(line);
                        if (tokens.length > 0 && "signature".equalsIgnoreCase(tokens[0])) {
                            if (tokens.length < 2) {
                                malformed = true;
                            } else {
                                signatures.add(tokens[1]);
                            }
                        }
                    } catch (IllegalArgumentException malformedLine) {
                        malformed = true;
                    }
                }
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        if (malformed || signatures.size() != 1) {
            return null;
        }
        String value = signatures.iterator().next();
        com.rusefi.core.RusEfiSignature parsed = SignatureHelper.parse(value);
        if (parsed == null || !wanted.getTarget().equalsIgnoreCase(parsed.getBundleTarget())
            || !FirmwareBranch.isSameBranch(wanted.getBranchName(), parsed.getBranch())) {
            return null;
        }
        return value;
    }

    private static boolean isArtifactIdentityValid(com.rusefi.core.RusEfiSignature signature,
                                                    BundleInfo wanted, boolean allowKansasLegacySrec) {
        if (signature == null || !FirmwareBranch.normalize(wanted.getBranchName())
            .equals(FirmwareBranch.normalize(signature.getBranch()))) {
            return false;
        }
        if (Boolean.TRUE.equals(signature.getIsLegacyFormat())) {
            return allowKansasLegacySrec && "lts-25kansas".equals(FirmwareBranch.normalize(wanted.getBranchName()));
        }
        return wanted.getTarget().equalsIgnoreCase(signature.getBundleTarget());
    }

    private static String zipDigest(Path zip) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(zip)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            StringBuilder result = new StringBuilder();
            for (byte value : digest.digest()) {
                result.append(String.format("%02x", value & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String copyZipEntry(Path zip, Path destination, String name) throws IOException {
        if (name == null) {
            return null;
        }
        Path target = destination.resolve(name).normalize();
        if (!target.getParent().equals(destination)) {
            throw new IOException("Unsafe firmware path: " + name);
        }
        try (ZipInputStream input = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (name.equals(entry.getName())) {
                    if (Files.exists(target)) {
                        if (!sameContents(target, input)) {
                            throw new IOException("Existing cached artifact differs from ZIP entry: " + name);
                        }
                        return target.toString();
                    }
                    Path temporary = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
                    try {
                        Files.copy(input, temporary);
                        try {
                            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                        } catch (IOException atomicMoveUnsupported) {
                            Files.move(temporary, target);
                        }
                    } finally {
                        Files.deleteIfExists(temporary);
                    }
                    return target.toString();
                }
            }
        }
        throw new IOException("Missing firmware entry: " + name);
    }

    private static boolean sameContents(Path file, InputStream expected) throws IOException {
        try (InputStream actual = new BufferedInputStream(Files.newInputStream(file))) {
            InputStream reference = new BufferedInputStream(expected);
            int next;
            while ((next = reference.read()) != -1) {
                if (actual.read() != next) {
                    return false;
                }
            }
            return actual.read() == -1;
        }
    }

    private static Path downloadFirmwareZip(FirmwareRollbackResolver.Build build, Path destination,
                                            boolean obfuscated,
                                            ConnectionAndMeta.DownloadProgressListener progress,
                                            Consumer<String> logger) throws IOException {
        String suffix = obfuscated ? "_obfuscated_public" : "";
        String fileName = ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties())
            + "_bundle_" + build.getBoard() + suffix + "_autoupdate.zip";
        Path localZip = destination.resolve(fileName);
        String baseUrl = build.getDirectoryUrl() + "autoupdate/";
        ConnectionAndMeta connectionAndMeta = null;
        boolean downloadStarted = false;
        try {
            connectionAndMeta = new ConnectionAndMeta(fileName).invoke(baseUrl);
            if (!checkFirmwareArchiveResponse(connectionAndMeta.getResponseCode())) {
                return null;
            }
            if (AutoupdateUtil.hasExistingFile(localZip.toString(), connectionAndMeta.getCompleteFileSize(),
                connectionAndMeta.getLastModified())) {
                logger.accept("Using cached firmware build " + build.getSha());
            } else {
                logger.accept("Downloading firmware build " + build.getSha()
                    + (obfuscated ? " (obfuscated)" : ""));
                downloadStarted = true;
                ConnectionAndMeta.downloadFile(localZip.toString(), connectionAndMeta, progress);
            }
            return localZip;
        } catch (IOException e) {
            if (downloadStarted) {
                Files.deleteIfExists(localZip);
            }
            log.info("Firmware ZIP download failed for " + fileName + ": " + e);
            throw e;
        } finally {
            if (connectionAndMeta != null && connectionAndMeta.getHttpConnection() != null) {
                connectionAndMeta.getHttpConnection().disconnect();
            }
        }
    }

    private static boolean isDfuBin(String lowerName) {
        return lowerName.endsWith("rusefi.bin")
            || (lowerName.contains("rusefi_") && lowerName.endsWith(".bin"));
    }

    public static final class FirmwareArtifacts {
        private final Optional<String> srecPath;
        private final Optional<String> binPath;
        private final BundleInfo bundleInfo;
        private final String firmwareSignature;
        private final String failureMessage;
        private final boolean candidateUnavailable;

        private FirmwareArtifacts(String srecPath, String binPath, BundleInfo bundleInfo) {
            this(srecPath, binPath, bundleInfo, null, null, false);
        }

        FirmwareArtifacts(String srecPath, String binPath, BundleInfo bundleInfo, String firmwareSignature) {
            this(srecPath, binPath, bundleInfo, firmwareSignature, null, false);
        }

        private FirmwareArtifacts(String srecPath, String binPath, BundleInfo bundleInfo, String firmwareSignature,
                                  String failureMessage, boolean candidateUnavailable) {
            this.srecPath = Optional.ofNullable(srecPath);
            this.binPath = Optional.ofNullable(binPath);
            this.bundleInfo = bundleInfo;
            this.firmwareSignature = firmwareSignature;
            this.failureMessage = failureMessage;
            this.candidateUnavailable = candidateUnavailable;
        }

        private static FirmwareArtifacts empty() {
            return new FirmwareArtifacts(null, null, null);
        }

        public static FirmwareArtifacts candidateUnavailable(String failureMessage) {
            return new FirmwareArtifacts(null, null, null, null, failureMessage, true);
        }

        public static FirmwareArtifacts failed(String failureMessage) {
            return new FirmwareArtifacts(null, null, null, null, failureMessage, false);
        }

        public Optional<String> getSrecPath() {
            return srecPath;
        }

        public Optional<String> getBinPath() {
            return binPath;
        }

        public BundleInfo getBundleInfo() {
            return bundleInfo;
        }

        public String getFirmwareSignature() {
            return firmwareSignature;
        }

        public String getFailureMessage() {
            return failureMessage;
        }

        public boolean isCandidateUnavailable() {
            return candidateUnavailable;
        }
    }

    /**
     * Firmware binaries that live at the root of an autoupdate zip. Deliberately excludes the console
     * jar, release.txt, shared_io.properties and the .ini
     */
    private static final Predicate<ZipEntry> isFirmwareArtifact = entry -> {
        if (entry.isDirectory())
            return false;
        String lower = entry.getName().toLowerCase();
        if (lower.contains("/") || lower.contains("\\"))
            return false;
        return lower.endsWith(".srec") || lower.endsWith(".hex")
            || lower.endsWith("rusefi.bin") || lower.endsWith("openblt.bin")
            // "rusefi_" (underscore) excludes rusefi-obfuscated.bin
            || (lower.contains("rusefi_") && lower.endsWith(".bin"));
    };

    /**
     * On Linux and macOS the bundle launcher is a shell script, and the executable bit does not always
     * survive the trip through the zip (older bundles, or an unzip tool that drops permissions).
     * {@link ProcessBuilder} would then fail with "Permission denied", so give it one best-effort
     * chance to fix itself. See #8360.
     */
    static void ensureLauncherIsExecutable(final String launcherFileName) {
        if (IS_WINDOWS) {
            return;
        }
        final File launcher = new File(launcherFileName);
        if (launcher.canExecute()) {
            return;
        }
        log.info(String.format("Launcher `%s` is not executable, trying to fix that", launcherFileName));
        if (!launcher.setExecutable(true, true)) {
            log.error(String.format("Failed to make `%s` executable", launcherFileName));
        }
    }

    /**
     * rusefi_updater.exe/invokes rusefi_console.jar - entry point is Launcher#main
     */
    private static boolean startConsoleAsANewProcess(final String consoleExeFileName, final String[] args) {
        if (!Files.exists(Paths.get(consoleExeFileName))) {
            log.error(String.format("File `%s` to launch isn't found", consoleExeFileName));
            if (!AutoupdateUtil.runHeadless) {
                ErrorMessageHelper.showErrorDialog(String.format("File `%s` to launch isn't found.", consoleExeFileName), "Error");
            }
            return false;
        }
        log.info(String.format("File `%s` to launch is found", consoleExeFileName));
        ensureLauncherIsExecutable(consoleExeFileName);
        final String[] processBuilderArgs = new String[args.length + 1];
        processBuilderArgs[0] = consoleExeFileName;
        System.arraycopy(args, 0, processBuilderArgs, 1, args.length);
        try {
            log.info(String.format("We're starting `%s` process", consoleExeFileName));
            new ProcessBuilder(processBuilderArgs).start();
            log.info(String.format("Process `%s` is started", consoleExeFileName));
            return true;
        } catch (final IOException e) {
            final String command = String.join(" ", processBuilderArgs);
            log.error(String.format("Failed to run `%s` command", command), e);
            if (!AutoupdateUtil.runHeadless) {
                ErrorMessageHelper.showErrorDialog(String.format(
                    "Error running `%s` command.\nPlease try to run it manually again.",
                    command
                ), "Error");
            }
            return false;
        }
    }

    public static class DownloadedAutoupdateFileInfo {
        final String zipFileName;
        final long lastModified;

        DownloadedAutoupdateFileInfo(final String zipFileName, final long lastModified) {
            this.zipFileName = zipFileName;
            this.lastModified = lastModified;
        }
    }

    /**
     * sad fact: java does not have a way to poll 'shift' key state, modifiers are only available via InputEvents!
     */
    private static boolean isSkipUpdater() {
        return Toolkit.getDefaultToolkit().getLockingKeyState(KeyEvent.VK_CAPS_LOCK);
    }


    /**
     * @return empty if we already have latest, or in case of error
     */
    public static Optional<DownloadedAutoupdateFileInfo> downloadAutoupdateZipFile(
        final BundleInfo info,
        final String baseUrl,
        boolean isObfuscated) {
        return downloadAutoupdateZipFileDetailed(info, baseUrl, isObfuscated).file;
    }

    private static DownloadResult downloadAutoupdateZipFileDetailed(
        final BundleInfo info,
        final String baseUrl,
        boolean isObfuscated) {
        if (isSkipUpdater()) {
            log.info("User wants to skip auto-update");
            return DownloadResult.of(UpdateOutcome.SKIPPED);
        }

        try {
            String suffix = isObfuscated ? "_obfuscated_public" : "";
            String folderName = info.getTarget() + "_" + info.getBranchName();
            String localFolder = userHomeSubDirectory + folderName + File.separator;
            new File(localFolder).mkdirs();

            String fileName = ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties()) + "_bundle_" + info.getTarget() + suffix + "_autoupdate" + ".zip";
            String localZipFileName = localFolder + fileName;
            ConnectionAndMeta connectionAndMeta = new ConnectionAndMeta(fileName).invoke(baseUrl);
            log.info("Local file " + localZipFileName);
            log.info("Remote file " + fileName);
            log.info("Server has " + connectionAndMeta.getCompleteFileSize() + " from " + new Date(connectionAndMeta.getLastModified()));

            if (isBundleUpToDate(localZipFileName, connectionAndMeta.getCompleteFileSize(),
                connectionAndMeta.getLastModified(), getInstalledConsoleJar())) {
                log.info("We already have latest update " + new Date(connectionAndMeta.getLastModified()));
                return DownloadResult.of(UpdateOutcome.UP_TO_DATE);
            }

            // todo: user could have waited hours to respond to question above, we probably need to re-establish connection
            long completeFileSize = connectionAndMeta.getCompleteFileSize();
            final long lastModified = connectionAndMeta.getLastModified();

            log.info(info + " " + completeFileSize + " bytes, last modified " + new Date(lastModified));

            AutoupdateUtil.downloadAutoupdateFile(localZipFileName, connectionAndMeta, TITLE);

            File file = new File(localZipFileName);
            file.setLastModified(lastModified);
            log.info("Downloaded " + file.length() + " bytes, lastModified=" + lastModified);

            return DownloadResult.updated(new DownloadedAutoupdateFileInfo(localZipFileName, lastModified));
        } catch (ReportedIOException e) {
            // we had already reported error with a UI dialog when we had parent frame
            log.error("Error downloading bundle: " + e);
        } catch (IOException e) {
            // we are here if error happened while we did not have UI frame
            // todo: open frame prior to network connection and keep frame opened while uncompressing?
            log.error("Error downloading bundle: " + e);
            if (!AutoupdateUtil.runHeadless) {
                ErrorMessageHelper.showErrorDialog(downloadErrorMessage(e), "Error");
            }
        }
        return DownloadResult.of(UpdateOutcome.FAILED);
    }

    /**
     * Text of the modal shown when the bundle download fails before any UI frame exists.
     */
    static String downloadErrorMessage(IOException e) {
        try {
            return AutoupdateUtil.downloadErrorMessage(e);
        } catch (LinkageError olderCoreUi) {
            // a newer autoupdate can run against an older core_ui, see AutoupdateUtil.CHECK_INTERNET_CONNECTION
            log.error("downloadErrorMessage: " + olderCoreUi);
            if (e instanceof UnknownHostException) {
                // DNS failure: rusefi.com is blocked in some regions #10191
                return AutoupdateUtil.CHECK_INTERNET_CONNECTION;
            }
            return "The download did not complete. Please try again.";
        }
    }
}
