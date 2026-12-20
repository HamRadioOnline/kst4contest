package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.UpdateError;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Prepares the launch of a downloaded update per installation type. {@link #prepare} blocks (hashing, copying,
 * a PowerShell check) and must run on a worker thread, never on the UI thread. Nothing here uses a shell, sudo or
 * pkexec; file paths and hashes reach PowerShell only through environment variables.
 */
public final class UpdateLauncher {

    private static final Logger LOG = Logger.getLogger(UpdateLauncher.class.getName());

    /**
     * Certificate subject the Windows package must be signed with, exactly as {@code Get-AuthenticodeSignature}
     * reports it (taken from the signed windows-package run on main). The umlaut is escaped so the source stays
     * ASCII; PowerShell receives the value through the UTF-16 environment block. An empty value makes the
     * Authenticode check fail, so Windows updates take the manual path.
     */
    public static final String EXPECTED_WINDOWS_PUBLISHER =
            "CN=Open Source Developer Philipp Wagner, O=Open Source Developer, L=Schmalkalden, S=Th\u00fcringen, C=DE";

    static final String OPEN_COMMAND = "/usr/bin/open";
    static final String ENV_FILE = "KST4C_UPDATE_FILE";
    static final String ENV_SHA256 = "KST4C_UPDATE_SHA256";
    static final String ENV_PID = "KST4C_UPDATE_PID";
    static final String ENV_PUBLISHER = "KST4C_UPDATE_PUBLISHER";
    static final String ENV_LOG = "KST4C_UPDATE_LOG";
    static final String ENV_HELPER_LOG = "KST4C_UPDATE_HELPER_LOG";
    static final String HELPER_LOG_NAME = "kst4contest-update-helper.log";
    static final String MSI_LOG_NAME = "kst4contest-msi-install.log";

    private static final String POWERSHELL_RELATIVE = "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
    /** Drive-letter path without control characters; UNC and device paths are refused. */
    private static final Pattern ABSOLUTE_WINDOWS_DIR = Pattern.compile("^[A-Za-z]:[\\\\/][^\\p{Cntrl}]+$");
    private static final long VERIFY_TIMEOUT_SECONDS = 30;

    /** The single place where files are moved; tests replace it to inject failures. */
    @FunctionalInterface
    interface FileMover {
        void move(Path from, Path to) throws IOException;
    }

    private final ProcessStarter starter;
    private final RuntimePackageTypeResolver resolver;
    private final Path updatesDir;
    private final Function<String, String> env;
    private final long ownPid;
    private final String publisher;
    private final FileMover mover;
    private final long verifyTimeoutSeconds;
    private final Clock clock = Clock.systemUTC();
    /** Only for the folder lock, which is shared with the download service and other instances. */
    private final UpdateStorage storage;

    public UpdateLauncher(ProcessStarter starter, RuntimePackageTypeResolver resolver, Path updatesDir,
                          Function<String, String> env, long ownPid) {
        this(starter, resolver, updatesDir, env, ownPid, EXPECTED_WINDOWS_PUBLISHER,
                (from, to) -> Files.move(from, to, StandardCopyOption.ATOMIC_MOVE), VERIFY_TIMEOUT_SECONDS);
    }

    UpdateLauncher(ProcessStarter starter, RuntimePackageTypeResolver resolver, Path updatesDir,
                   Function<String, String> env, long ownPid, String publisher, FileMover mover,
                   long verifyTimeoutSeconds) {
        this.starter = starter;
        this.resolver = resolver;
        this.updatesDir = updatesDir.toAbsolutePath().normalize();
        this.storage = new UpdateStorage(this.updatesDir, clock);
        this.env = env;
        this.ownPid = ownPid;
        this.publisher = publisher;
        this.mover = mover;
        this.verifyTimeoutSeconds = verifyTimeoutSeconds;
    }

    /**
     * Re-checks the file and does everything that must happen before shutdown. Holds the lock of the updates
     * folder while it runs, so no clean-up, download or second instance touches the file -- or swaps the
     * AppImage -- meanwhile; when the folder is busy the plan fails with {@link UpdateError#BUSY}. Never waits
     * for the lock.
     *
     * @param type           the installed package type
     * @param file           the downloaded file; ignored for types that only show a hint. It must sit directly in
     *                       the updates folder and carry a valid name for the type's package, else the plan
     *                       fails with {@link UpdateError#POLICY}
     * @param expectedSha256 hash the file must still have
     */
    public UpdateLaunchPlan prepare(PackageType type, Path file, String expectedSha256) {
        if (!type.allowsDownload()) {
            return UpdateLaunchPlan.hintOnly();
        }
        Optional<UpdateStorage.FolderLock> lock = storage.tryLock();
        if (lock.isEmpty()) {
            return UpdateLaunchPlan.failed(UpdateError.BUSY, null);
        }
        try (UpdateStorage.FolderLock held = lock.get()) {
            return prepareLocked(type, file, expectedSha256);
        }
    }

    private UpdateLaunchPlan prepareLocked(PackageType type, Path file, String expectedSha256) {
        Path abs = file.toAbsolutePath().normalize();
        Path name = abs.getFileName();
        if (name == null || !insideUpdatesDir(abs)
                || !UpdateDownloadPolicy.isValidFileName(name.toString(), type.feedPackage())) {
            // Defence in depth: only a package the download service wrote can be launched.
            return UpdateLaunchPlan.failed(UpdateError.POLICY, null);
        }
        UpdateError recheck = recheck(abs, expectedSha256);
        if (recheck != null) {
            return UpdateLaunchPlan.failed(recheck, null);
        }
        markPrepared(abs);
        String sha = expectedSha256.toLowerCase(java.util.Locale.ROOT);
        switch (type) {
            case WINDOWS_MSI:
                return prepareMsi(abs, sha);
            case WINDOWS_ZIP:
                return verifyAuthenticode(abs)
                        ? UpdateLaunchPlan.manual(updatesDir, abs.getFileName().toString())
                        : UpdateLaunchPlan.failed(UpdateError.AUTHENTICODE, updatesDir);
            case MACOS_DMG:
                List<String> command = List.of(OPEN_COMMAND, abs.toString());
                return UpdateLaunchPlan.exiting(() -> starter.start(command, Map.of()));
            case LINUX_APPIMAGE:
                return prepareAppImage(abs, sha);
            default:
                return UpdateLaunchPlan.hintOnly();
        }
    }

    /**
     * Whether {@code file} sits directly in the updates folder. The folder is compared by its real path, so an
     * alias of the same folder (for example {@code /var} and {@code /private/var} on macOS) counts; the file
     * itself is not resolved, because a link there is refused by the recheck.
     */
    private boolean insideUpdatesDir(Path file) {
        Path parent = file.getParent();
        if (parent == null) {
            return false;
        }
        if (parent.equals(updatesDir)) {
            return true;
        }
        try {
            return parent.toRealPath().equals(updatesDir.toRealPath());
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Touches the package, so the clean-up of every instance keeps it for {@link UpdateStorage#PREPARED_PACKAGE_GRACE}
     * after this instance released the folder lock and before the installer opens it. A failure only loses that
     * protection; it is no reason to stop the launch.
     */
    private void markPrepared(Path file) {
        try {
            Files.setLastModifiedTime(file, FileTime.from(clock.instant()));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not mark the prepared update package", e);
        }
    }

    private UpdateError recheck(Path file, String expectedSha256) {
        if (expectedSha256 == null || !UpdateStorage.isRegularNonLink(file)) {
            return UpdateError.CHECKSUM_MISMATCH;
        }
        try {
            return UpdateDownloadService.sha256(file).equalsIgnoreCase(expectedSha256)
                    ? null : UpdateError.CHECKSUM_MISMATCH;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not hash the update file", e);
            return UpdateError.IO;
        }
    }

    // ---- Windows ----

    private UpdateLaunchPlan prepareMsi(Path file, String sha) {
        if (!verifyAuthenticode(file)) {
            return UpdateLaunchPlan.failed(UpdateError.AUTHENTICODE, updatesDir);
        }
        String powershell = powershellPath();
        if (powershell == null) {
            return UpdateLaunchPlan.failed(UpdateError.AUTHENTICODE, updatesDir);
        }
        List<String> command = encodedCommand(powershell, WindowsScripts.INSTALL_MSI);
        Map<String, String> environment = new HashMap<>();
        environment.put(ENV_FILE, file.toString());
        environment.put(ENV_SHA256, sha);
        environment.put(ENV_PID, Long.toString(ownPid));
        environment.put(ENV_PUBLISHER, publisher);
        environment.put(ENV_LOG, updatesDir.resolve(MSI_LOG_NAME).toString());
        environment.put(ENV_HELPER_LOG, updatesDir.resolve(HELPER_LOG_NAME).toString());
        return UpdateLaunchPlan.exiting(() -> starter.start(command, Map.copyOf(environment)));
    }

    /** True only for a valid signature from {@link #publisher}; an empty publisher fails without any process. */
    private boolean verifyAuthenticode(Path file) {
        if (publisher == null || publisher.isEmpty()) {
            return false;
        }
        String powershell = powershellPath();
        if (powershell == null) {
            return false;
        }
        Process process = null;
        try {
            process = starter.start(encodedCommand(powershell, WindowsScripts.VERIFY),
                    Map.of(ENV_FILE, file.toString(), ENV_PUBLISHER, publisher));
            if (!process.waitFor(verifyTimeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not run the Authenticode check", e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        }
    }

    private static List<String> encodedCommand(String powershell, String script) {
        return List.of(powershell, "-NoProfile", "-NonInteractive", "-EncodedCommand", WindowsScripts.encoded(script));
    }

    /** Absolute Windows PowerShell path from {@code SystemRoot}, or {@code null} when that is missing or relative. */
    private String powershellPath() {
        String root = env.apply("SystemRoot");
        if (root == null || !ABSOLUTE_WINDOWS_DIR.matcher(root).matches()) {
            return null;
        }
        while (root.endsWith("\\") || root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return root + POWERSHELL_RELATIVE;
    }

    // ---- AppImage ----

    private UpdateLaunchPlan prepareAppImage(Path file, String sha) {
        UpdateLaunchPlan fallback = UpdateLaunchPlan.manual(updatesDir, file.getFileName().toString());
        Path current = resolver.appImagePath().map(p -> p.toAbsolutePath().normalize()).orElse(null);
        Path dir = current == null ? null : current.getParent();
        if (dir == null || !Files.isWritable(dir)) {
            return fallback;
        }
        Path temp = dir.resolve(current.getFileName() + ".new-" + System.nanoTime());
        try {
            try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {
                Files.copy(file, out);
            }
            makeExecutable(temp);
            if (!UpdateDownloadService.sha256(temp).equalsIgnoreCase(sha)) {
                deleteQuietly(temp);
                return UpdateLaunchPlan.failed(UpdateError.CHECKSUM_MISMATCH, null);
            }
        } catch (IOException e) {
            LOG.log(Level.INFO, "AppImage folder is not usable, keeping the file in the updates folder", e);
            deleteQuietly(temp);
            return fallback;
        }
        Path old = dir.resolve(current.getFileName() + ".old");
        boolean movedAway = false;
        try {
            Files.deleteIfExists(old);
            mover.move(current, old);
            movedAway = true;
            mover.move(temp, current);
            return UpdateLaunchPlan.exiting(null);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "AppImage replacement failed, restoring the previous state", e);
            if (movedAway) {
                try {
                    mover.move(old, current);
                } catch (IOException restore) {
                    LOG.log(Level.SEVERE, "Could not restore the AppImage from " + old, restore);
                }
            }
            deleteQuietly(temp);
            return UpdateLaunchPlan.failed(UpdateError.IO, updatesDir);
        }
    }

    private static void makeExecutable(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (UnsupportedOperationException e) {
            if (!path.toFile().setExecutable(true, false)) {
                throw new IOException("Cannot mark " + path + " executable");
            }
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.log(Level.FINE, "Could not remove " + path, e);
        }
    }
}
