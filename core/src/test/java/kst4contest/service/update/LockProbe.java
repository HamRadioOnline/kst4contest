package kst4contest.service.update;

import java.nio.file.Path;
import java.time.Clock;

/**
 * Run in a separate JVM by {@link UpdateStorageTest}: tries the lock of the given updates folder and prints
 * {@code free} or {@code held}. A separate process is the only honest witness for a POSIX record lock, because
 * every lock of one process is invisible to that process itself.
 */
public final class LockProbe {

    private LockProbe() {
    }

    public static void main(String[] args) {
        UpdateStorage storage = new UpdateStorage(Path.of(args[0]), Clock.systemUTC());
        var lock = storage.tryLock();
        System.out.println(lock.isPresent() ? "free" : "held");
        lock.ifPresent(UpdateStorage.FolderLock::close);
    }
}
