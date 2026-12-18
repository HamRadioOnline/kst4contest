package kst4contest.service.update;

import kst4contest.observe.MutableValue;
import kst4contest.observe.ObservableValue;
import kst4contest.observe.SimpleValue;
import kst4contest.service.update.model.DownloadProgress;
import kst4contest.service.update.model.UpdateDownloadResult;
import kst4contest.service.update.model.UpdateError;
import kst4contest.service.update.model.UpdatePackageInfo;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads one release package and proves it against the signed {@code SHA256SUMS.txt} of the same tag.
 * There is never an unverified file: without the release key, a valid signature and a checksum line for the
 * file there is no download, and the package only appears at {@link UpdateStorage#target} once its size and
 * SHA-256 match. All work runs on the executor; {@link #download} and {@link #cancel} return at once.
 */
public final class UpdateDownloadService {

    private static final Logger LOG = Logger.getLogger(UpdateDownloadService.class.getName());

    private static final String SUMS_NAME = "SHA256SUMS.txt";
    private static final String SIG_NAME = "SHA256SUMS.txt.sig";
    /** Free space that must remain on top of the package itself. */
    private static final long DISK_RESERVE_BYTES = 50L * 1024 * 1024;
    /** {@code <64 hex>  <name>} as written by sha256sum; a single space and {@code *} mark binary mode. */
    private static final Pattern SUMS_LINE = Pattern.compile("^([0-9A-Fa-f]{64}) [ *](.+)$");

    private final UpdateHttp http;
    private final UpdateDownloadPolicy policy;
    private final PublicKey releaseKey;
    private final BiFunction<String, String, URI> urlBuilder;
    private final UpdateStorage storage;
    private final ExecutorService executor;
    private final Clock clock;
    private final Duration connectTimeout;
    private final Duration totalTimeout;
    private final MutableValue<DownloadProgress> progress = new SimpleValue<>(new DownloadProgress(0, 0));
    private final AtomicReference<Run> active = new AtomicReference<>();
    /** Closes the body stream of a cancelled run; never the caller's thread, which may be the event thread. */
    private volatile Executor streamCloser = UpdateDownloadService::closeOnOwnThread;
    /** Runs after a package is verified, before it is published; tests cancel here. */
    private volatile Runnable afterVerificationHook = () -> { };
    /** Runs after the outcome of a run is fixed, before it is returned; tests cancel here. */
    private volatile Runnable afterOutcomeHook = () -> { };

    public UpdateDownloadService(UpdateHttp http, BuildInfo info, UpdateStorage storage,
                                 ExecutorService executor, Clock clock) {
        this(http, UpdateDownloadPolicy.production(info.repository()), info.releaseKey().orElse(null),
                info::downloadUrl, storage, executor, clock, UpdateLimits.CONNECT_TIMEOUT,
                UpdateLimits.TOTAL_TIMEOUT);
    }

    /** Explicit policy, key and URL scheme; the key may be {@code null}. Visible for tests. */
    UpdateDownloadService(UpdateHttp http, UpdateDownloadPolicy policy, PublicKey releaseKey,
                          BiFunction<String, String, URI> urlBuilder, UpdateStorage storage,
                          ExecutorService executor, Clock clock, Duration connectTimeout, Duration totalTimeout) {
        this.http = http;
        this.policy = policy;
        this.releaseKey = releaseKey;
        this.urlBuilder = urlBuilder;
        this.storage = storage;
        this.executor = executor;
        this.clock = clock;
        this.connectTimeout = connectTimeout;
        this.totalTimeout = totalTimeout;
    }

    /** Bytes received of the current or last package; listeners run on the executor thread. */
    public ObservableValue<DownloadProgress> progress() {
        return progress;
    }

    /**
     * Starts the download and returns at once. The future never fails: every problem is an
     * {@link UpdateDownloadResult} with an error. A second call while one runs yields {@link UpdateError#BUSY}.
     *
     * @param version the semantic version of the release tag, without {@code v}
     */
    public CompletableFuture<UpdateDownloadResult> download(UpdatePackageInfo pkg, String version) {
        Run run = new Run();
        if (!active.compareAndSet(null, run)) {
            return CompletableFuture.completedFuture(UpdateDownloadResult.failure(UpdateError.BUSY));
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return execute(pkg, version, run);
                } finally {
                    active.compareAndSet(run, null);
                }
            }, executor);
        } catch (RejectedExecutionException e) {
            // Settled through the same step as every other run: a cancel that won is reported as such.
            UpdateDownloadResult result = failed(run, UpdateError.IO);
            active.compareAndSet(run, null);
            return CompletableFuture.completedFuture(result);
        }
    }

    private static void closeOnOwnThread(Runnable close) {
        Thread thread = new Thread(close, "update-cancel");
        thread.setDaemon(true);
        thread.start();
    }

    /** Replaces how a cancelled run's stream is closed. Visible for tests. */
    void setStreamCloser(Executor closer) {
        this.streamCloser = closer;
    }

    /** Visible for tests. */
    void setAfterVerificationHook(Runnable hook) {
        this.afterVerificationHook = hook;
    }

    /** Visible for tests. */
    void setAfterOutcomeHook(Runnable hook) {
        this.afterOutcomeHook = hook;
    }

    /**
     * Aborts the running download, if any: the result becomes {@link UpdateError#CANCELLED} -- never a success,
     * even when the package was already verified -- and the temp file is deleted. Sets the flag at once and hands
     * the close of the open body stream to another thread, so it never blocks the caller (the event thread).
     * A run whose outcome is already fixed is left alone.
     *
     * @return true if a running download was cancelled; false if none ran or its outcome was already fixed
     */
    public boolean cancel() {
        Run run = active.get();
        return run != null && run.cancel(streamCloser);
    }

    /**
     * The SHA-256 the signed {@code SHA256SUMS.txt} lists for {@code fileName}, as lower-case hex. Empty when
     * the key, a file, the signature or the line is missing or wrong. Blocks on the network: not for the UI
     * thread.
     */
    public Optional<String> expectedSha256(String version, String fileName) {
        try {
            checkVersion(version);
            if (fileName == null || !UpdateLimits.FILE_NAME.matcher(fileName).matches()) {
                return Optional.empty();
            }
            return Optional.of(fetchExpected(version, fileName, new Run()));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** SHA-256 of the file content as lower-case hex. */
    public static String sha256(Path file) throws IOException {
        MessageDigest digest = newDigest();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                digest.update(buffer, 0, n);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private UpdateDownloadResult execute(UpdatePackageInfo pkg, String version, Run run) {
        try {
            UpdateDownloadResult result = transfer(pkg, version, run);
            // One atomic step decides between this success and a cancel: whichever wins is what is reported.
            if (!run.finish()) {
                return UpdateDownloadResult.failure(UpdateError.CANCELLED);
            }
            afterOutcomeHook.run();
            return result;
        } catch (Failure f) {
            return failed(run, f.error);
        } catch (UpdateHttpException e) {
            return failed(run, e.error());
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Update download failed", e);
            return failed(run, UpdateError.IO);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Unexpected failure during the update download", e);
            return failed(run, UpdateError.IO);
        }
    }

    /** Ends a failed run; a cancel that won the race is reported as such. */
    private static UpdateDownloadResult failed(Run run, UpdateError error) {
        return UpdateDownloadResult.failure(run.finish() ? error : UpdateError.CANCELLED);
    }

    private UpdateDownloadResult transfer(UpdatePackageInfo pkg, String version, Run run)
            throws Failure, IOException {
        if (pkg == null || pkg.packageType() == null) {
            throw new Failure(UpdateError.POLICY);
        }
        checkVersion(version);
        // The caller picked the package for the installed type; the policy still rejects types without download.
        if (policy.checkPackage(pkg, pkg.packageType()).isPresent()) {
            throw new Failure(UpdateError.POLICY);
        }
        String fileName = pkg.fileName();
        URI packageUri = checkedUri(version, fileName);
        if (releaseKey == null) {
            throw new Failure(UpdateError.CHECKSUM_MISSING);
        }
        Optional<UpdateStorage.FolderLock> lock = storage.tryLock();
        if (lock.isEmpty()) {
            throw new Failure(UpdateError.BUSY);
        }
        try {
            run.throwIfCancelled();
            String expected = fetchExpected(version, fileName, run);
            Path target = storage.target(fileName);
            if (existingMatches(target, pkg.fileSizeBytes(), expected)) {
                afterVerificationHook.run();
                // Hashing a large file takes a while; a cancel meanwhile must not turn into a success.
                run.throwIfCancelled();
                return UpdateDownloadResult.success(target, expected);
            }
            if (storage.usableSpace() <= pkg.fileSizeBytes() + DISK_RESERVE_BYTES) {
                throw new Failure(UpdateError.DISK_SPACE);
            }
            return downloadVerified(packageUri, pkg.fileSizeBytes(), expected, target, run);
        } finally {
            lock.get().close();
        }
    }

    private UpdateDownloadResult downloadVerified(URI packageUri, long size, String expected, Path target, Run run)
            throws Failure, IOException {
        Path temp = storage.newTempFile();
        try {
            MessageDigest digest = newDigest();
            Instant deadline = clock.instant().plus(totalTimeout);
            ProgressTracker tracker = new ProgressTracker(size, deadline, run);
            progress.set(new DownloadProgress(0, size));
            long received;
            HttpResponse<InputStream> response = http.get(packageUri, connectTimeout);
            try (InputStream body = response.body()) {
                run.stream = body;
                run.throwIfCancelled();
                try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
                    received = http.copyBody(new DigestInputStream(body, digest), out, size, tracker);
                }
            } finally {
                run.stream = null;
            }
            run.throwIfCancelled();
            if (received != size) {
                throw new Failure(UpdateError.CHECKSUM_MISMATCH);
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(expected)) {
                throw new Failure(UpdateError.CHECKSUM_MISMATCH);
            }
            afterVerificationHook.run();
            run.throwIfCancelled();
            moveIntoPlace(temp, target);
            return UpdateDownloadResult.success(target, actual);
        } finally {
            deleteQuietly(temp);
        }
    }

    private static void moveIntoPlace(Path temp, Path target) throws IOException {
        // A leftover file or link at the target is removed first; a link is deleted, never followed.
        Files.deleteIfExists(target);
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target);
        }
    }

    private static boolean existingMatches(Path target, long size, String expected) {
        if (!UpdateStorage.isRegularNonLink(target)) {
            return false;
        }
        try {
            return Files.size(target) == size && sha256(target).equals(expected);
        } catch (IOException e) {
            return false;
        }
    }

    /** Fetches and verifies the checksum list and returns the hash for {@code fileName}. */
    private String fetchExpected(String version, String fileName, Run run) throws Failure, IOException {
        if (releaseKey == null) {
            throw new Failure(UpdateError.CHECKSUM_MISSING);
        }
        URI sumsUri = checkedUri(version, SUMS_NAME);
        URI sigUri = checkedUri(version, SIG_NAME);
        byte[] sums = fetchSmall(sumsUri, UpdateLimits.MAX_CHECKSUMS_BYTES, run);
        byte[] signature = fetchSmall(sigUri, UpdateLimits.MAX_SIGNATURE_BYTES, run);
        if (!UpdateSignatureVerifier.verify(releaseKey, sums, new String(signature, StandardCharsets.UTF_8))) {
            throw new Failure(UpdateError.SIGNATURE);
        }
        return findHash(sums, fileName);
    }

    private static String findHash(byte[] sums, String fileName) throws Failure {
        Set<String> hashes = new HashSet<>();
        for (String line : new String(sums, StandardCharsets.UTF_8).split("\n")) {
            String clean = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (clean.isEmpty()) {
                continue;
            }
            Matcher m = SUMS_LINE.matcher(clean);
            if (!m.matches()) {
                // The release job writes nothing else: a stray line means a list it did not write.
                throw new Failure(UpdateError.CHECKSUM_MISSING);
            }
            if (m.group(2).equals(fileName)) {
                hashes.add(m.group(1).toLowerCase(java.util.Locale.ROOT));
            }
        }
        // Two different hashes for one name cannot both be right; refuse rather than pick one.
        if (hashes.size() != 1) {
            throw new Failure(UpdateError.CHECKSUM_MISSING);
        }
        return hashes.iterator().next();
    }

    private byte[] fetchSmall(URI uri, long maxBytes, Run run) throws Failure, IOException {
        run.throwIfCancelled();
        HttpResponse<InputStream> response;
        try {
            response = http.get(uri, connectTimeout);
        } catch (UpdateHttpException e) {
            // a missing checksum file is the same as no checksum
            throw e.error() == UpdateError.HTTP_STATUS ? new Failure(UpdateError.CHECKSUM_MISSING) : e;
        }
        try (InputStream body = response.body()) {
            run.stream = body;
            run.throwIfCancelled();
            return http.readBody(body, maxBytes);
        } finally {
            run.stream = null;
        }
    }

    private URI checkedUri(String version, String fileName) throws Failure {
        URI uri = urlBuilder.apply(version, fileName);
        if (policy.checkDownloadUrl(uri, version, fileName).isPresent()) {
            throw new Failure(UpdateError.POLICY);
        }
        return uri;
    }

    private static void checkVersion(String version) throws Failure {
        if (version == null || !UpdateLimits.APP_VERSION.matcher(version).matches()) {
            throw new Failure(UpdateError.POLICY);
        }
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not delete temp file " + path.getFileName(), e);
        }
    }

    /** Reports the byte total, enforces the total time and the user's cancel, sets progress once per percent. */
    private final class ProgressTracker implements UpdateHttp.BodyProgress {
        private final long size;
        private final Instant deadline;
        private final Run run;
        private long lastPercent;

        ProgressTracker(long size, Instant deadline, Run run) {
            this.size = size;
            this.deadline = deadline;
            this.run = run;
        }

        @Override
        public void accept(long received) throws IOException {
            if (run.isCancelled()) {
                throw new UpdateHttpException(UpdateError.CANCELLED, "Cancelled");
            }
            if (clock.instant().isAfter(deadline)) {
                throw new UpdateHttpException(UpdateError.TIMEOUT, "Download exceeded the total time limit");
            }
            long percent = received * 100 / size;
            if (percent > lastPercent) {
                lastPercent = percent;
                progress.set(new DownloadProgress(received, size));
            }
        }
    }

    /**
     * State of one download call, so a cancel can never hit the next one. A run ends exactly once: either
     * {@link #finish} or {@link #cancel} wins the transition out of RUNNING, never both.
     */
    private static final class Run {
        private static final int RUNNING = 0;
        private static final int DONE = 1;
        private static final int CANCELLED = 2;

        private final AtomicInteger state = new AtomicInteger(RUNNING);
        volatile InputStream stream;

        /** Ends the run as finished; false when a cancel came first. */
        boolean finish() {
            return state.compareAndSet(RUNNING, DONE) || state.get() == DONE;
        }

        boolean isCancelled() {
            return state.get() == CANCELLED;
        }

        /** Cancels a running run; false when it already ended, then nothing changes. */
        boolean cancel(Executor closer) {
            if (!state.compareAndSet(RUNNING, CANCELLED)) {
                return false;
            }
            InputStream current = stream;
            if (current != null) {
                try {
                    closer.execute(() -> {
                        try {
                            current.close();
                        } catch (IOException ignored) {
                            // the blocked read fails either way
                        }
                    });
                } catch (RuntimeException e) {
                    // no thread for the close: the state still ends the run at the next progress step
                }
            }
            return true;
        }

        void throwIfCancelled() throws Failure {
            if (isCancelled()) {
                throw new Failure(UpdateError.CANCELLED);
            }
        }
    }

    /** A download step failed with a category the caller reports. */
    private static final class Failure extends IOException {
        private final UpdateError error;

        Failure(UpdateError error) {
            super(error.name());
            this.error = error;
        }
    }
}
