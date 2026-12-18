package kst4contest.service.update;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UpdateStorageTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @TempDir
    Path dir;

    private UpdateStorage storage() throws Exception {
        Files.createDirectories(dir.resolve("updates"));
        return new UpdateStorage(dir.resolve("updates"), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** Writes a package last modified well before the grace time, so clean-up may remove it. */
    private static Path oldPackage(Path file, byte[] content) throws Exception {
        Files.write(file, content);
        Files.setLastModifiedTime(file, FileTime.from(NOW.minus(UpdateStorage.PREPARED_PACKAGE_GRACE).minusSeconds(60)));
        return file;
    }

    @Test
    void secondLockFails() throws Exception {
        UpdateStorage a = storage();
        UpdateStorage b = storage();
        Optional<UpdateStorage.FolderLock> first = a.tryLock();
        assertTrue(first.isPresent());
        try {
            assertTrue(b.tryLock().isEmpty());
        } finally {
            first.get().close();
        }
        Optional<UpdateStorage.FolderLock> again = b.tryLock();
        assertTrue(again.isPresent());
        again.get().close();
    }

    /** What a second process sees when it tries the lock of {@code updates}. */
    private String probeFromAnotherProcess(Path updates) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process probe = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
                LockProbe.class.getName(), updates.toString()).redirectErrorStream(true).start();
        assertTrue(probe.waitFor(60, java.util.concurrent.TimeUnit.SECONDS), "probe did not finish");
        String out = new String(probe.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, probe.exitValue(), out);
        return out.trim();
    }

    @Test
    void aLosingCallerInTheSameJvmDoesNotReleaseTheWinnersLock() throws Exception {
        UpdateStorage winner = storage();
        UpdateStorage loser = storage();
        UpdateStorage.FolderLock held = winner.tryLock().orElseThrow();
        try {
            assertEquals("held", probeFromAnotherProcess(dir.resolve("updates")));
            // POSIX record locks belong to the process: closing any channel on the file would drop it.
            assertTrue(loser.tryLock().isEmpty());
            assertTrue(winner.tryLock().isEmpty(), "not re-entrant either");
            assertEquals("held", probeFromAnotherProcess(dir.resolve("updates")),
                    "the losers must not have released the winner's lock");
        } finally {
            held.close();
        }
        assertEquals("free", probeFromAnotherProcess(dir.resolve("updates")));
        held.close(); // idempotent
        loser.tryLock().orElseThrow().close();
    }

    @Test
    void anUnexpectedRuntimeExceptionDoesNotLeaveTheFolderLockedForThisJvm() throws Exception {
        UpdateStorage broken = storage();
        broken.setChannelOpener(path -> {
            throw new IllegalStateException("unexpected");
        });
        assertThrows(IllegalStateException.class, broken::tryLock);
        // The JVM flag must be free again, otherwise every later caller in this JVM is locked out.
        UpdateStorage.FolderLock lock = storage().tryLock().orElseThrow();
        lock.close();
    }

    @Test
    void aPackagePreparedWithinTheGraceTimeStaysEvenWhenNotKept() throws Exception {
        UpdateStorage s = storage();
        Path fresh = s.target("KST4Contest-1.51.0.msi");
        Path old = s.target("KST4Contest-1.49.0.msi");
        Files.write(fresh, new byte[]{1});
        Files.write(old, new byte[]{2});
        // Another instance prepared "fresh" a moment ago; its installer has not opened it yet.
        Files.setLastModifiedTime(fresh, FileTime.from(NOW.minus(Duration.ofMinutes(59))));
        Files.setLastModifiedTime(old, FileTime.from(NOW.minus(Duration.ofMinutes(61))));
        s.cleanUp(Optional.of("KST4Contest-1.52.0.msi"));
        assertTrue(Files.exists(fresh), "a package touched within the grace time stays");
        assertFalse(Files.exists(old), "an older package that is not kept goes");
    }

    @Test
    void cleanUpKeepsCurrentRemovesOthers() throws Exception {
        UpdateStorage s = storage();
        Path keep = s.target("KST4Contest-1.50.0.msi");
        Path other = s.target("KST4Contest-1.49.0.msi");
        oldPackage(keep, new byte[]{1});   // old: only the name may keep it, not the grace time
        oldPackage(other, new byte[]{2});
        Path freshTemp = s.newTempFile();
        s.tryLock().orElseThrow().close();

        s.cleanUp(Optional.of("KST4Contest-1.50.0.msi"));

        assertTrue(Files.exists(keep));
        assertFalse(Files.exists(other));
        assertTrue(Files.exists(freshTemp), "a fresh temp file may belong to a running download");
        assertTrue(Files.exists(dir.resolve("updates").resolve(".lock")));
    }

    @Test
    void cleanUpIfIdleAsksTheSkipUnderTheLockAndThenDeletesNothing() throws Exception {
        UpdateStorage s = storage();
        Path planned = s.target("KST4Contest-1.51.0.msi");
        oldPackage(planned, new byte[]{1});
        UpdateStorage probe = storage();
        java.util.concurrent.atomic.AtomicBoolean askedUnderLock = new java.util.concurrent.atomic.AtomicBoolean();
        // A launch was planned after the caller's early check but before the lock was taken.
        assertFalse(s.cleanUpIfIdle(Optional.empty(), () -> {
            askedUnderLock.set(probe.tryLock().isEmpty());
            return true;
        }));
        assertTrue(askedUnderLock.get(), "the skip must be asked while the folder lock is held");
        assertTrue(Files.exists(planned), "a skipped clean-up deletes nothing");
        s.tryLock().orElseThrow().close();

        assertTrue(s.cleanUpIfIdle(Optional.empty(), () -> false));
        assertFalse(Files.exists(planned));
    }

    @Test
    void cleanUpIfIdleSkipsWhileAnotherHolderHasTheLock() throws Exception {
        UpdateStorage s = storage();
        Path other = s.target("KST4Contest-1.49.0.msi");
        oldPackage(other, new byte[]{2});
        // Another instance (or the launch preparation) holds the folder.
        UpdateStorage.FolderLock held = storage().tryLock().orElseThrow();
        try {
            assertFalse(s.cleanUpIfIdle(Optional.empty()));
            assertTrue(Files.exists(other), "nothing is removed under someone else's lock");
        } finally {
            held.close();
        }
        assertTrue(s.cleanUpIfIdle(Optional.empty()));
        assertFalse(Files.exists(other));
        // The clean-up released its lock again.
        s.tryLock().orElseThrow().close();
    }

    @Test
    void cleanUpWithoutKeepRemovesAllPackages() throws Exception {
        UpdateStorage s = storage();
        Path p = s.target("a.msi");
        oldPackage(p, new byte[]{1});
        s.cleanUp(Optional.empty());
        assertFalse(Files.exists(p));
    }

    @Test
    void cleanUpLeavesFeedCacheCheckTimeAndLogs() throws Exception {
        UpdateStorage s = storage();
        Path updates = dir.resolve("updates");
        Files.createDirectories(updates);
        Path feed = Files.write(updates.resolve("kst4ContestVersionInfo.xml"), new byte[]{1});
        Path sig = Files.write(updates.resolve("kst4ContestVersionInfo.xml.sig"), new byte[]{1});
        Path lastCheck = Files.write(updates.resolve("last-check"), new byte[]{1});
        Path msiLog = Files.write(updates.resolve("kst4contest-msi-install.log"), new byte[]{1});
        Path appImage = oldPackage(updates.resolve("KST4Contest-1.49.0-x86_64.AppImage"), new byte[]{1});
        Path dmg = oldPackage(updates.resolve("KST4Contest-1.49.0-arm64.dmg"), new byte[]{1});

        s.cleanUp(Optional.empty());

        assertTrue(Files.exists(feed), "the feed cache lives in the same folder");
        assertTrue(Files.exists(sig));
        assertTrue(Files.exists(lastCheck), "the check rhythm lives in the same folder");
        assertTrue(Files.exists(msiLog), "the installer log must survive the next start");
        assertFalse(Files.exists(appImage));
        assertFalse(Files.exists(dmg));
    }

    @Test
    void cleanUpTempFilesKeepsPackagesAndFreshTempFiles() throws Exception {
        UpdateStorage s = storage();
        Path pkg = Files.write(s.target("KST4Contest-1.51.0.msi"), new byte[]{1});
        Path old = s.newTempFile();
        Files.setLastModifiedTime(old, FileTime.from(NOW.minus(Duration.ofDays(1)).minusSeconds(60)));
        Path young = s.newTempFile();
        Files.setLastModifiedTime(young, FileTime.from(NOW.minus(Duration.ofHours(23))));

        s.cleanUpTempFiles();

        assertTrue(Files.exists(pkg), "a package of the current offer must survive the start");
        assertFalse(Files.exists(old));
        assertTrue(Files.exists(young), "a fresh temp file may belong to a running download");
    }

    @Test
    void cleanUpTempFilesWithoutFolderDoesNothing() {
        new UpdateStorage(dir.resolve("absent"), Clock.fixed(NOW, ZoneOffset.UTC)).cleanUpTempFiles();
        assertFalse(Files.exists(dir.resolve("absent")));
    }

    @Test
    void oldTempFilesRemoved() throws Exception {
        UpdateStorage s = storage();
        Path old = s.newTempFile();
        Files.setLastModifiedTime(old, FileTime.from(NOW.minus(Duration.ofDays(1)).minusSeconds(60)));
        Path young = s.newTempFile();
        Files.setLastModifiedTime(young, FileTime.from(NOW.minus(Duration.ofHours(23))));

        s.cleanUp(Optional.empty());

        assertFalse(Files.exists(old));
        assertTrue(Files.exists(young));
    }

    @Test
    void newTempFilesAreUnique() throws Exception {
        UpdateStorage s = storage();
        Path a = s.newTempFile();
        Path b = s.newTempFile();
        assertNotEquals(a, b);
        assertEquals(dir.resolve("updates").toAbsolutePath().normalize(), a.toAbsolutePath().getParent());
    }

    @Test
    void symlinkIsNotRegular() throws Exception {
        Path real = Files.write(dir.resolve("real.bin"), new byte[]{1});
        Path link = dir.resolve("link.bin");
        try {
            Files.createSymbolicLink(link, real);
        } catch (UnsupportedOperationException | java.io.IOException e) {
            assumeTrue(false, "symbolic links not available");
        }
        assertTrue(UpdateStorage.isRegularNonLink(real));
        assertFalse(UpdateStorage.isRegularNonLink(link));
        assertFalse(UpdateStorage.isRegularNonLink(dir.resolve("missing")));
        assertFalse(UpdateStorage.isRegularNonLink(dir));
    }

    @Test
    void targetRejectsNamesOutsideTheFolder() throws Exception {
        UpdateStorage s = storage();
        assertThrows(IllegalArgumentException.class, () -> s.target("..\\x"));
        assertThrows(IllegalArgumentException.class, () -> s.target("../x.msi"));
        assertThrows(IllegalArgumentException.class, () -> s.target(".hidden"));
        assertThrows(IllegalArgumentException.class, () -> s.target("C:evil.msi"));
        assertThrows(IllegalArgumentException.class, () -> s.target(null));
        assertEquals(dir.resolve("updates").resolve("ok-1.msi").toAbsolutePath().normalize(),
                s.target("ok-1.msi"));
    }
}
