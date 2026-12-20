package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.UpdateError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UpdateLauncherTest {

    private static final String PUBLISHER = "CN=Test Publisher";
    private static final String SYSTEM_ROOT = "C:\\Windows";
    private static final String POWERSHELL = "C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";

    @TempDir
    Path tmp;

    Path updates;
    RecordingStarter starter;

    @BeforeEach
    void setUp() throws IOException {
        updates = Files.createDirectory(tmp.resolve("updates"));
        starter = new RecordingStarter();
    }

    static final class Call {
        final List<String> command;
        final Map<String, String> env;

        Call(List<String> command, Map<String, String> env) {
            this.command = command;
            this.env = env;
        }
    }

    static final class RecordingStarter implements ProcessStarter {
        final List<Call> calls = new ArrayList<>();
        int exitCode = 0;
        boolean hang = false;
        FakeProcess last;

        @Override
        public Process start(List<String> command, Map<String, String> env) {
            calls.add(new Call(command, env));
            last = new FakeProcess(exitCode, hang);
            return last;
        }
    }

    static final class FakeProcess extends Process {
        private final int exit;
        private final boolean hang;
        boolean destroyed;

        FakeProcess(int exit, boolean hang) {
            this.exit = exit;
            this.hang = hang;
        }

        @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
        @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
        @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        @Override public int waitFor() { return exit; }
        @Override public boolean waitFor(long timeout, TimeUnit unit) { return !hang; }
        @Override public int exitValue() { return exit; }
        @Override public void destroy() { destroyed = true; }
        @Override public Process destroyForcibly() { destroyed = true; return this; }
    }

    private Path download(String name, String content) throws IOException {
        Path file = updates.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    private static String sha(Path file) throws IOException {
        return UpdateDownloadService.sha256(file);
    }

    private RuntimePackageTypeResolver resolver(Path appImage) {
        Map<String, String> env = appImage == null ? Map.of() : Map.of("APPIMAGE", appImage.toString());
        return new RuntimePackageTypeResolver(k -> null, env::get, Files::isRegularFile);
    }

    private UpdateLauncher launcher(String publisher, Path appImage, Map<String, String> env,
                                    UpdateLauncher.FileMover mover) {
        return new UpdateLauncher(starter, resolver(appImage), updates, env::get, 4242L, publisher, mover, 5);
    }

    private UpdateLauncher launcher(String publisher) {
        return launcher(publisher, null, Map.of("SystemRoot", SYSTEM_ROOT), Files::move);
    }

    private static String decode(String base64) {
        return new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_16LE);
    }

    @Test
    void msiPlanUsesAbsolutePowerShellAndEnv() throws Exception {
        Path msi = download("KST4Contest-1.51.0.msi", "msi-bytes");
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.WINDOWS_MSI, msi, sha(msi).toUpperCase());

        assertTrue(plan.ok());
        assertTrue(plan.exitsApplication());
        assertEquals(1, starter.calls.size(), "only the verify call before shutdown");
        assertEquals(WindowsScripts.load(WindowsScripts.VERIFY), decode(starter.calls.get(0).command.get(4)));

        plan.launchAfterShutdown();
        assertEquals(2, starter.calls.size());
        Call launch = starter.calls.get(1);
        assertEquals(List.of(POWERSHELL, "-NoProfile", "-NonInteractive", "-EncodedCommand",
                WindowsScripts.encoded(WindowsScripts.INSTALL_MSI)), launch.command);
        assertEquals(WindowsScripts.load(WindowsScripts.INSTALL_MSI), decode(launch.command.get(4)));
        assertEquals(msi.toAbsolutePath().toString(), launch.env.get("KST4C_UPDATE_FILE"));
        assertEquals(sha(msi), launch.env.get("KST4C_UPDATE_SHA256"));
        assertEquals("4242", launch.env.get("KST4C_UPDATE_PID"));
        assertEquals(PUBLISHER, launch.env.get("KST4C_UPDATE_PUBLISHER"));
        assertTrue(launch.env.get("KST4C_UPDATE_LOG").startsWith(updates.toAbsolutePath().toString()));
        String helperLog = launch.env.get("KST4C_UPDATE_HELPER_LOG");
        assertTrue(helperLog.startsWith(updates.toAbsolutePath().toString()));
        assertFalse(launch.command.stream().anyMatch(c -> c.contains(helperLog)));
        for (String part : launch.command) {
            assertFalse(part.contains(updates.toString()), "no path in the command list");
            assertFalse(part.contains(sha(msi)), "no hash in the command list");
        }
        for (Call call : starter.calls) {
            assertFalse(call.command.stream().anyMatch(c -> c.contains(msi.getFileName().toString())));
        }
    }

    @Test
    void officialPublisherIsTheCertumSubject() {
        assertEquals("CN=Open Source Developer Philipp Wagner, O=Open Source Developer, L=Schmalkalden, "
                + "S=Th\u00fcringen, C=DE", UpdateLauncher.EXPECTED_WINDOWS_PUBLISHER);
    }

    @Test
    void emptyPublisherFailsWithoutStartingPowerShell() throws Exception {
        Path msi = download("a.msi", "x");
        UpdateLaunchPlan plan = launcher("").prepare(PackageType.WINDOWS_MSI, msi, sha(msi));
        assertFalse(plan.ok());
        assertEquals(UpdateError.AUTHENTICODE, plan.error().orElseThrow());
        assertEquals(updates.toAbsolutePath().normalize(), plan.folderToOpen().orElseThrow());
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void missingOrRelativeSystemRootGivesManualPath() throws Exception {
        Path msi = download("a.msi", "x");
        for (Map<String, String> env : List.of(Map.<String, String>of(), Map.of("SystemRoot", "Windows"),
                Map.of("SystemRoot", "\\Windows"),
                Map.of("SystemRoot", "\\\\host\\share"), Map.of("SystemRoot", "\\\\?\\C:\\Windows"),
                Map.of("SystemRoot", "\\\\.\\C:\\Windows"))) {
            UpdateLaunchPlan plan = launcher(PUBLISHER, null, env, Files::move)
                    .prepare(PackageType.WINDOWS_MSI, msi, sha(msi));
            assertFalse(plan.ok());
            assertEquals(UpdateError.AUTHENTICODE, plan.error().orElseThrow());
            assertTrue(plan.folderToOpen().isPresent());
        }
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void authenticodeFailureGivesManualPath() throws Exception {
        starter.exitCode = 1;
        Path msi = download("a.msi", "x");
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.WINDOWS_MSI, msi, sha(msi));
        assertFalse(plan.ok());
        assertFalse(plan.exitsApplication());
        assertEquals(UpdateError.AUTHENTICODE, plan.error().orElseThrow());
        assertEquals(updates.toAbsolutePath().normalize(), plan.folderToOpen().orElseThrow());
        plan.launchAfterShutdown();
        assertEquals(1, starter.calls.size(), "only the verify call, nothing launched");
    }

    @Test
    void authenticodeTimeoutKillsProcess() throws Exception {
        starter.hang = true;
        Path msi = download("a.msi", "x");
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.WINDOWS_MSI, msi, sha(msi));
        assertFalse(plan.ok());
        assertEquals(UpdateError.AUTHENTICODE, plan.error().orElseThrow());
        assertTrue(starter.last.destroyed);
    }

    @Test
    void windowsZipVerifiesThenOpensFolderWithoutExit() throws Exception {
        Path msi = download("a.msi", "x");
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.WINDOWS_ZIP, msi, sha(msi));
        assertTrue(plan.ok());
        assertFalse(plan.exitsApplication());
        assertEquals(updates.toAbsolutePath().normalize(), plan.folderToOpen().orElseThrow());
        assertEquals("a.msi", plan.newFileName().orElseThrow());
        assertEquals(1, starter.calls.size());
        plan.launchAfterShutdown();
        assertEquals(1, starter.calls.size());

        starter.exitCode = 1;
        UpdateLaunchPlan failed = launcher(PUBLISHER).prepare(PackageType.WINDOWS_ZIP, msi, sha(msi));
        assertEquals(UpdateError.AUTHENTICODE, failed.error().orElseThrow());
    }

    @Test
    void prepareRefreshesThePackagesTimeSoAnotherInstanceKeepsIt() throws Exception {
        Path dmg = download("a.dmg", "dmg");
        java.nio.file.attribute.FileTime old = java.nio.file.attribute.FileTime.from(
                java.time.Instant.now().minus(java.time.Duration.ofDays(3)));
        Files.setLastModifiedTime(dmg, old);
        assertTrue(launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, dmg, sha(dmg)).ok());
        java.time.Instant touched = Files.getLastModifiedTime(dmg).toInstant();
        assertTrue(touched.isAfter(java.time.Instant.now().minus(java.time.Duration.ofMinutes(5))),
                "prepare marks the package as just prepared: " + touched);
    }

    @Test
    void dmgPlanUsesUsrBinOpen() throws Exception {
        Path dmg = download("a.dmg", "dmg");
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, dmg, sha(dmg));
        assertTrue(plan.ok());
        assertTrue(plan.exitsApplication());
        assertTrue(starter.calls.isEmpty());
        plan.launchAfterShutdown();
        assertEquals(List.of("/usr/bin/open", dmg.toAbsolutePath().toString()), starter.calls.get(0).command);
    }

    @Test
    void swappedFileIsNotLaunched() throws Exception {
        for (PackageType type : List.of(PackageType.WINDOWS_MSI, PackageType.WINDOWS_ZIP, PackageType.MACOS_DMG,
                PackageType.LINUX_APPIMAGE)) {
            Path file = download("a" + type.feedPackage().fileExtension(), "original");
            String expected = sha(file);
            Files.writeString(file, "swapped");
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(type, file, expected);
            assertFalse(plan.ok(), type.name());
            assertEquals(UpdateError.CHECKSUM_MISMATCH, plan.error().orElseThrow());
            plan.launchAfterShutdown();
        }
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void fileOutsideTheUpdatesFolderIsRefusedBeforeAnything() throws Exception {
        Path elsewhere = Files.createDirectory(tmp.resolve("elsewhere"));
        for (PackageType type : List.of(PackageType.WINDOWS_MSI, PackageType.WINDOWS_ZIP, PackageType.MACOS_DMG,
                PackageType.LINUX_APPIMAGE)) {
            Path file = elsewhere.resolve("a" + type.feedPackage().fileExtension());
            Files.writeString(file, "x");
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(type, file, sha(file));
            assertFalse(plan.ok(), type.name());
            assertEquals(UpdateError.POLICY, plan.error().orElseThrow(), type.name());
            plan.launchAfterShutdown();
        }
        Path nested = Files.createDirectory(updates.resolve("sub")).resolve("a.dmg");
        Files.writeString(nested, "x");
        assertEquals(UpdateError.POLICY,
                launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, nested, sha(nested)).error().orElseThrow());
        Path traversal = updates.resolve("sub").resolve("..").resolve("..").resolve("elsewhere").resolve("a.dmg");
        assertEquals(UpdateError.POLICY,
                launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, traversal, sha(traversal)).error().orElseThrow());
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void fileNameMustFitTheInstalledType() throws Exception {
        for (String name : List.of("a.exe", "a.dmg", ".hidden.msi", "CON.msi")) {
            Path file = download(name, "x");
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.WINDOWS_MSI, file, sha(file));
            assertEquals(UpdateError.POLICY, plan.error().orElseThrow(), name);
        }
        Path msi = download("b.msi", "x");
        assertEquals(UpdateError.POLICY,
                launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, msi, sha(msi)).error().orElseThrow());
        assertEquals(UpdateError.POLICY,
                launcher(PUBLISHER).prepare(PackageType.LINUX_APPIMAGE, msi, sha(msi)).error().orElseThrow());
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void preparationIsBusyWhileTheUpdatesFolderIsLocked() throws Exception {
        Path dmg = download("a.dmg", "dmg");
        UpdateStorage other = new UpdateStorage(updates, java.time.Clock.systemUTC());
        UpdateStorage.FolderLock held = other.tryLock().orElseThrow();
        try {
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, dmg, sha(dmg));
            assertFalse(plan.ok());
            assertEquals(UpdateError.BUSY, plan.error().orElseThrow());
        } finally {
            held.close();
        }
        assertTrue(launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, dmg, sha(dmg)).ok());
        // The preparation released the folder again.
        other.tryLock().orElseThrow().close();
    }

    @Test
    void appImageSwapHoldsTheFolderLock() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("apps-locked"));
        Path installed = dir.resolve("KST4Contest.AppImage");
        Files.writeString(installed, "old-bytes");
        Path download = download("n.AppImage", "new");
        UpdateStorage other = new UpdateStorage(updates, java.time.Clock.systemUTC());
        List<Boolean> lockedDuringMove = new ArrayList<>();
        UpdateLauncher.FileMover probe = (from, to) -> {
            java.util.Optional<UpdateStorage.FolderLock> l = other.tryLock();
            lockedDuringMove.add(l.isEmpty());
            l.ifPresent(UpdateStorage.FolderLock::close);
            Files.move(from, to);
        };
        UpdateLaunchPlan plan = launcher(PUBLISHER, installed, Map.of(), probe)
                .prepare(PackageType.LINUX_APPIMAGE, download, sha(download));
        assertTrue(plan.ok());
        assertFalse(lockedDuringMove.isEmpty());
        assertTrue(lockedDuringMove.stream().allMatch(b -> b), "a second instance cannot swap meanwhile");
    }

    @Test
    void symbolicLinkIsRejected() throws Exception {
        Path real = download("real.dmg", "x");
        Path link = updates.resolve("link.dmg");
        try {
            Files.createSymbolicLink(link, real);
        } catch (UnsupportedOperationException | IOException e) {
            assumeTrue(false, "no symlinks");
        }
        UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(PackageType.MACOS_DMG, link, sha(real));
        assertEquals(UpdateError.CHECKSUM_MISMATCH, plan.error().orElseThrow());
    }

    @Test
    void appImageReplacesUnderOldName() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("apps"));
        Path installed = dir.resolve("KST4Contest.AppImage");
        Files.writeString(installed, "old-bytes");
        Path download = download("KST4Contest-1.51.0.AppImage", "new-bytes");

        UpdateLaunchPlan plan = launcher(PUBLISHER, installed, Map.of(), Files::move)
                .prepare(PackageType.LINUX_APPIMAGE, download, sha(download));

        assertTrue(plan.ok());
        assertTrue(plan.exitsApplication());
        assertEquals("new-bytes", Files.readString(installed));
        assertTrue(Files.isExecutable(installed));
        assertEquals("old-bytes", Files.readString(dir.resolve("KST4Contest.AppImage.old")));
        try (var names = Files.list(dir)) {
            assertEquals(2, names.count(), "no temp file left");
        }
        plan.launchAfterShutdown();
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void existingOldIsReplaced() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("apps"));
        Path installed = dir.resolve("K.AppImage");
        Files.writeString(installed, "current");
        Files.writeString(dir.resolve("K.AppImage.old"), "ancient");
        Path download = download("n.AppImage", "new");

        assertTrue(launcher(PUBLISHER, installed, Map.of(), Files::move)
                .prepare(PackageType.LINUX_APPIMAGE, download, sha(download)).ok());

        assertEquals("new", Files.readString(installed));
        assertEquals("current", Files.readString(dir.resolve("K.AppImage.old")));
    }

    @Test
    void renameFailureRestoresOldState() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("apps"));
        Path installed = dir.resolve("K.AppImage");
        Files.writeString(installed, "current");
        Path download = download("n.AppImage", "new");
        int[] count = {0};
        UpdateLauncher.FileMover failSecond = (from, to) -> {
            if (++count[0] == 2) {
                throw new IOException("boom");
            }
            Files.move(from, to);
        };

        UpdateLaunchPlan plan = launcher(PUBLISHER, installed, Map.of(), failSecond)
                .prepare(PackageType.LINUX_APPIMAGE, download, sha(download));

        assertFalse(plan.ok());
        assertEquals(UpdateError.IO, plan.error().orElseThrow());
        assertEquals("current", Files.readString(installed));
        try (var names = Files.list(dir)) {
            assertEquals(List.of("K.AppImage"), names.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void readOnlyAppImageDirFallsBack() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("ro"));
        Path installed = dir.resolve("K.AppImage");
        Files.writeString(installed, "current");
        Path download = download("n.AppImage", "new");
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
        } catch (UnsupportedOperationException e) {
            assumeTrue(false, "no posix");
        }
        try {
            assumeTrue(!Files.isWritable(dir), "running as a user that ignores permissions");
            UpdateLaunchPlan plan = launcher(PUBLISHER, installed, Map.of(), Files::move)
                    .prepare(PackageType.LINUX_APPIMAGE, download, sha(download));
            assertTrue(plan.ok());
            assertFalse(plan.exitsApplication());
            assertEquals(updates.toAbsolutePath().normalize(), plan.folderToOpen().orElseThrow());
            assertEquals("n.AppImage", plan.newFileName().orElseThrow());
            assertEquals("current", Files.readString(installed));
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void hintTypesNeverStartProcess() throws Exception {
        for (PackageType type : EnumSet.of(PackageType.FLATPAK, PackageType.UNKNOWN, PackageType.LINUX_DEB,
                PackageType.LINUX_RPM, PackageType.LINUX_ARCH)) {
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(type, null, null);
            assertTrue(plan.ok(), type.name());
            assertFalse(plan.exitsApplication());
            assertTrue(plan.folderToOpen().isEmpty());
            plan.launchAfterShutdown();
        }
        assertTrue(starter.calls.isEmpty());
    }

    @Test
    void noCommandContainsSudoOrPkexec() throws Exception {
        Path file = download("a.msi", "x");
        String sha = sha(file);
        for (PackageType type : PackageType.values()) {
            UpdateLaunchPlan plan = launcher(PUBLISHER).prepare(type, file, sha);
            plan.launchAfterShutdown();
        }
        for (Call call : starter.calls) {
            for (String part : call.command) {
                assertFalse(part.contains("sudo") || part.contains("pkexec"), part);
            }
        }
        assertFalse(starter.calls.isEmpty());
    }

    @Test
    void scriptsReadOnlyEnvironmentAndAreNonEmpty() {
        for (String res : List.of(WindowsScripts.VERIFY, WindowsScripts.INSTALL_MSI)) {
            String script = WindowsScripts.load(res);
            assertTrue(script.contains("$env:KST4C_UPDATE_FILE"));
            assertArrayEquals(script.getBytes(StandardCharsets.UTF_16LE),
                    Base64.getDecoder().decode(WindowsScripts.encoded(res)));
        }
    }

    @Test
    void installScriptOrderAndLogging() {
        String script = WindowsScripts.load(WindowsScripts.INSTALL_MSI);
        int wait = script.indexOf("Wait-Process");
        int alive = script.indexOf("Get-Process");
        int hash = script.indexOf("Get-FileHash");
        int sig = script.indexOf("Get-AuthenticodeSignature");
        int msi = script.indexOf("msiexec.exe");
        assertTrue(wait > 0 && wait < alive && alive < hash && hash < sig && sig < msi, "step order");
        assertTrue(script.contains("-PassThru"));
        assertTrue(script.contains("Add-Content -LiteralPath $env:KST4C_UPDATE_HELPER_LOG"));
        // The single real exit lives in Finish, which logs first; every other path calls Finish.
        int finish = script.indexOf("function Finish");
        int exit = script.indexOf("exit $Code");
        assertTrue(finish > 0 && exit > finish);
        assertEquals(exit, script.lastIndexOf("exit $"), "no other exit statement");
        assertTrue(script.indexOf("Write-HelperLog", finish) < exit, "Finish logs before exiting");
        assertTrue(script.contains("Finish 4"));
        int nullCheck = script.indexOf("if ($null -eq $p.ExitCode)");
        assertTrue(nullCheck > msi, "null check after the installer start");
        assertTrue(nullCheck < script.indexOf("Finish $p.ExitCode"), "null check before the final Finish");
        assertTrue(script.contains("Finish 5"));
        assertTrue(script.contains("$_.Exception.Message"));
    }

    @Test
    void scriptsAvoidDynamicExecution() {
        for (String res : List.of(WindowsScripts.VERIFY, WindowsScripts.INSTALL_MSI)) {
            String script = WindowsScripts.load(res).toLowerCase();
            assertFalse(script.contains("invoke-expression"));
            assertFalse(script.contains("iex "));
            assertFalse(script.contains("$args"));
        }
    }

    @Test
    void verifyScriptComparesStatusAndSubject() {
        String script = WindowsScripts.load(WindowsScripts.VERIFY);
        assertTrue(script.contains("$signature.Status -eq 'Valid'"));
        assertTrue(script.contains("$signature.SignerCertificate.Subject -eq $env:KST4C_UPDATE_PUBLISHER"));
    }
}
