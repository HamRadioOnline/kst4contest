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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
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
    /**
     * A package modified this recently stays in every clean-up: the launch preparation of any instance touches
     * it, and the installer may open it only after that instance released the folder lock.
     */
    static final Duration PREPARED_PACKAGE_GRACE = Duration.ofHours(1);

    private final Path dir;
    private final Clock clock;

    /** Opens the lock file; replaceable only so tests can make the open fail unexpectedly. */
    @FunctionalInterface
    interface ChannelOpener {
        FileChannel open(Path lockFile) throws IOException;
    }

    private volatile ChannelOpener channelOpener =
            lockFile -> FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);

    public UpdateStorage(Path updatesDir, Clock clock) {
        this.dir = updatesDir.toAbsolutePath().normalize();
        this.clock = clock;
    }

    /**
     * One flag per lock file and JVM, taken before any channel is opened. POSIX record locks belong to the
     * process, and closing any channel on the file releases them: a second caller in this JVM that opened its
     * own channel, failed to lock and closed it again would silently drop the first caller's lock. A flag, not
     * a {@code ReentrantLock}, because it is neither re-entrant nor bound to the taking thread.
     */
    private static final ConcurrentHashMap<Path, AtomicBoolean> JVM_HOLDERS = new ConcurrentHashMap<>();

    /** The held lock of the update folder; {@link #close()} releases it and is idempotent. */
    public static final class FolderLock implements AutoCloseable {
        private final FileChannel channel;
        private final AtomicBoolean jvmFlag;
        private boolean closed;

        private FolderLock(FileChannel channel, AtomicBoolean jvmFlag) {
            this.channel = channel;
            this.jvmFlag = jvmFlag;
        }

        /** Closes the channel, which releases the file lock, then frees the lock for this JVM. */
        @Override
        public synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            closeQuietly(channel);
            jvmFlag.set(false);
        }
    }

    /**
     * Takes the exclusive lock on {@code .lock}. Empty when another instance, or another holder in this JVM,
     * has it; a holder in this JVM is detected before any channel is opened, so a losing caller never touches
     * the file. Never waits. The caller releases it with {@link FolderLock#close()}.
     */
    public Optional<FolderLock> tryLock() {
        Path lockFile;
        try {
            Files.createDirectories(dir);
            lockFile = dir.toRealPath().resolve(LOCK_NAME);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not lock the update folder", e);
            return Optional.empty();
        }
        AtomicBoolean flag = JVM_HOLDERS.computeIfAbsent(lockFile, key -> new AtomicBoolean());
        if (!flag.compareAndSet(false, true)) {
            return Optional.empty();
        }
        FileChannel channel = null;
        boolean handedOut = false;
        try {
            channel = channelOpener.open(lockFile);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                // Another process holds it; this JVM held nothing on the file, so closing is harmless.
                return Optional.empty();
            }
            Optional<FolderLock> held = Optional.of(new FolderLock(channel, flag));
            handedOut = true;
            return held;
        } catch (IOException | OverlappingFileLockException e) {
            LOG.log(Level.WARNING, "Could not lock the update folder", e);
            return Optional.empty();
        } finally {
            // Every path without a returned lock, unexpected runtime exceptions included, frees the flag.
            if (!handedOut) {
                closeQuietly(channel);
                flag.set(false);
            }
        }
    }

    void setChannelOpener(ChannelOpener opener) {
        this.channelOpener = opener;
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
     * signature, the time of the last check, the installer logs, the lock -- is never touched. A package modified
     * within {@link #PREPARED_PACKAGE_GRACE} stays as well, even when it is not {@code keepFileName}: another
     * instance may have just prepared it for launch. A later clean-up removes it. Call it while holding the lock,
     * or before any download starts.
     */
    public void cleanUp(Optional<String> keepFileName) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        Instant cutoff = clock.instant().minus(TEMP_MAX_AGE);
        Instant preparedCutoff = clock.instant().minus(PREPARED_PACKAGE_GRACE);
        try (Stream<Path> entries = Files.list(dir)) {
            entries.forEach(entry -> cleanUpEntry(entry, keepFileName, cutoff, preparedCutoff));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not clean the update folder", e);
        }
    }

    /**
     * {@link #cleanUp} under the folder lock. Skips and returns {@code false} when another holder -- a download,
     * a launch preparation, another instance -- has the lock; the next check cleans up then. Never waits.
     */
    public boolean cleanUpIfIdle(Optional<String> keepFileName) {
        return cleanUpIfIdle(keepFileName, () -> false);
    }

    /**
     * {@link #cleanUpIfIdle(Optional)} that also skips when {@code skip} says so. {@code skip} is asked after the
     * lock is taken, so a reason to skip that arose while this caller waited for the lock still counts: no one
     * holding the lock can make it true and then lose the file to this clean-up.
     *
     * @return {@code true} only if the clean-up ran
     */
    public boolean cleanUpIfIdle(Optional<String> keepFileName, BooleanSupplier skip) {
        Optional<FolderLock> lock = tryLock();
        if (lock.isEmpty()) {
            LOG.fine("Update folder busy, clean-up skipped");
            return false;
        }
        try (FolderLock held = lock.get()) {
            if (skip.getAsBoolean()) {
                LOG.fine("Clean-up skipped on request");
                return false;
            }
            cleanUp(keepFileName);
            return true;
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
                    .forEach(entry -> cleanUpEntry(entry, Optional.empty(), cutoff, Instant.MAX));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not clean the update folder", e);
        }
    }

    private static boolean isTempName(String name) {
        return name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX);
    }

    private void cleanUpEntry(Path entry, Optional<String> keep, Instant cutoff, Instant preparedCutoff) {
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
                Instant modified = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toInstant();
                if (modified.isBefore(preparedCutoff)) {
                    Files.deleteIfExists(entry);
                }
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
