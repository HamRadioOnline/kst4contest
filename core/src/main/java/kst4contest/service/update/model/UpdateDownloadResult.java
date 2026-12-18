package kst4contest.service.update.model;

import java.nio.file.Path;
import java.util.Optional;

/** Outcome of a package download: a verified file with its SHA-256, or the reason there is none. */
public class UpdateDownloadResult {

    private final Path file;
    private final String sha256;
    private final UpdateError error;

    private UpdateDownloadResult(Path file, String sha256, UpdateError error) {
        this.file = file;
        this.sha256 = sha256;
        this.error = error;
    }

    /** A file that matched the signed checksum list; {@code sha256} is lower-case hex. */
    public static UpdateDownloadResult success(Path file, String sha256) {
        return new UpdateDownloadResult(file, sha256, null);
    }

    public static UpdateDownloadResult failure(UpdateError error) {
        return new UpdateDownloadResult(null, null, error);
    }

    public boolean ok() {
        return error == null;
    }

    public Optional<Path> file() {
        return Optional.ofNullable(file);
    }

    public Optional<String> sha256() {
        return Optional.ofNullable(sha256);
    }

    public Optional<UpdateError> error() {
        return Optional.ofNullable(error);
    }
}
