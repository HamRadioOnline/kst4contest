package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * The update folder: lock against a second download, target and temp file names, and clean-up.
 * File names are validated here as well, so a name can never leave the folder.
 */
public class UpdateStorage {

    private static final Logger LOG = Logger.getLogger(UpdateStorage.class.getName());

    static final String LOCK_NAME = ".lock";
    static final String TEMP_PREFIX = "download-";
    static final String TEMP_SUFFIX = ".tmp";
    private static final Duration TEMP_MAX_AGE = Duration.ofDays(1);

    private final Path dir;
    private final Clock clock;

    public UpdateStorage(Path updatesDir, Clock clock) {
        this.dir = updatesDir.toAbsolutePath().normalize();
        this.clock = clock;
    }

    /**
     * Takes the exclusive lock on {@code .lock}. Empty when another instance, or another holder in this JVM,
     * has it. The caller releases it by closing {@code lock.acquiredBy()}, which also closes the file.
     */
    public Optional<FileLock> tryLock() {
        FileChannel channel = null;
        try {
            Files.createDirectories(dir);
            channel = FileChannel.open(dir.resolve(LOCK_NAME), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                channel.close();
                return Optional.empty();
            }
            return Optional.of(lock);
        } catch (OverlappingFileLockException e) {
            closeQuietly(channel);
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not lock the update folder", e);
            closeQuietly(channel);
            return Optional.empty();
        }
    }

    /**
     * The path of a downloaded package.
     *
     * @throws IllegalArgumentException if the name breaks the file name rule or would not sit directly in the folder
     */
    public Path target(String fileName) {
        if (fileName == null || !UpdateLimits.FILE_NAME.matcher(fileName).matches()) {
            throw new IllegalArgumentException("Invalid update file name");
        }
        Path resolved = dir.resolve(fileName).normalize();
        if (!dir.equals(resolved.getParent())) {
            throw new IllegalArgumentException("Update file name leaves the update folder");
        }
        return resolved;
    }

    /** A new, empty, uniquely named temp file in the update folder. */
    public Path newTempFile() throws IOException {
        Files.createDirectories(dir);
        return Files.createTempFile(dir, TEMP_PREFIX, TEMP_SUFFIX);
    }

    /** Free bytes on the volume of the update folder. */
    long usableSpace() throws IOException {
        Files.createDirectories(dir);
        return Files.getFileStore(dir).getUsableSpace();
    }

    /**
     * Removes temp files older than one day and every package except {@code keepFileName}. Fresh temp files
     * stay: another instance may still be writing them. A package is a file with a package extension
     * ({@code .msi}, {@code .dmg}, {@code .AppImage}); everything else in the folder -- the feed cache, its
     * signature, the time of the last check, the installer logs, the lock -- is never touched. Call it while
     * holding the lock, or before any download starts.
     */
    public void cleanUp(Optional<String> keepFileName) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        Instant cutoff = clock.instant().minus(TEMP_MAX_AGE);
        try (Stream<Path> entries = Files.list(dir)) {
            entries.forEach(entry -> cleanUpEntry(entry, keepFileName, cutoff));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not clean the update folder", e);
        }
    }

    /**
     * {@link #cleanUp} under the folder lock. Skips and returns {@code false} when another holder -- a download,
     * a launch preparation, another instance -- has the lock; the next check cleans up then. Never waits.
     */
    public boolean cleanUpIfIdle(Optional<String> keepFileName) {
        Optional<FileLock> lock = tryLock();
        if (lock.isEmpty()) {
            LOG.fine("Update folder busy, clean-up skipped");
            return false;
        }
        try {
            cleanUp(keepFileName);
            return true;
        } finally {
            release(lock.get());
        }
    }

    /** Releases a lock from {@link #tryLock()} by closing its channel; never throws. */
    static void release(FileLock lock) {
        try {
            lock.acquiredBy().close();
        } catch (IOException e) {
            LOG.log(Level.FINE, "Could not release the update folder lock", e);
        }
    }

    /**
     * Removes only temp files older than one day; packages stay. For the start, before any check: which
     * package belongs to the current offer is not known yet.
     */
    public void cleanUpTempFiles() {
        if (!Files.isDirectory(dir)) {
            return;
        }
        Instant cutoff = clock.instant().minus(TEMP_MAX_AGE);
        try (Stream<Path> entries = Files.list(dir)) {
            entries.filter(entry -> isTempName(entry.getFileName().toString()))
                    .forEach(entry -> cleanUpEntry(entry, Optional.empty(), cutoff));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not clean the update folder", e);
        }
    }

    private static boolean isTempName(String name) {
        return name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX);
    }

    private void cleanUpEntry(Path entry, Optional<String> keep, Instant cutoff) {
        String name = entry.getFileName().toString();
        if (name.equals(LOCK_NAME) || !UpdateLimits.FILE_NAME.matcher(name).matches()
                || Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            if (isTempName(name)) {
                Instant modified = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toInstant();
                if (modified.isBefore(cutoff)) {
                    Files.deleteIfExists(entry);
                }
            } else if (isPackageName(name) && (keep.isEmpty() || !keep.get().equals(name))) {
                Files.deleteIfExists(entry);
            }
        } catch (IOException e) {
            LOG.log(Level.FINE, "Could not remove " + name, e);
        }
    }

    private static boolean isPackageName(String name) {
        for (PackageType type : PackageType.values()) {
            String extension = type.fileExtension();
            if (extension != null && name.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    /** A regular file that is not a symbolic link; {@code false} for links, folders and missing paths. */
    public static boolean isRegularNonLink(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException ignored) {
                // nothing left to release
            }
        }
    }
}
