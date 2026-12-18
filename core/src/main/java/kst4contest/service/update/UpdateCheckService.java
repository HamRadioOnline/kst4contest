package kst4contest.service.update;

import kst4contest.model.UpdateInformation;
import kst4contest.observe.MutableValue;
import kst4contest.observe.ObservableValue;
import kst4contest.observe.SimpleValue;
import kst4contest.service.update.model.FeedFetchResult;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.ParsedUpdateFeed;
import kst4contest.service.update.model.ResultSource;
import kst4contest.service.update.model.UpdateCheckResult;
import kst4contest.service.update.model.UpdateCheckState;
import kst4contest.service.update.model.UpdateError;
import kst4contest.service.update.model.UpdatePackageInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Orchestrates the update check: rhythm, feed source, version comparison and package selection.
 *
 * <p>Every check runs on the injected executor, never on the caller thread, because the feed source
 * may block on the network without an overall deadline. The result is published on that executor
 * thread; a listener that touches a UI toolkit must hand over through {@code UiDispatcher}.
 * At most one check runs at a time: a second request attaches to the running one.</p>
 */
public final class UpdateCheckService {

    private static final Logger LOG = Logger.getLogger(UpdateCheckService.class.getName());

    /** A startup check within this time of the last successful network check reads the cache only. */
    static final Duration RHYTHM = Duration.ofHours(24);
    /** A cache older than this produces no indicator. */
    static final Duration MAX_CACHE_AGE = Duration.ofDays(14);

    private static final String ARCH_ARM64 = "arm64";
    private static final String ARCH_X86_64 = "x86_64";

    private final FeedSource feedSource;
    private final BuildInfo info;
    private final RuntimePackageTypeResolver resolver;
    private final Clock clock;
    private final Path lastCheckFile;
    private final ExecutorService executor;
    private final Supplier<String> osArch;
    private final BooleanSupplier rosetta;
    private final UpdateDownloadPolicy packagePolicy;
    private final MutableValue<UpdateCheckResult> result = new SimpleValue<>();

    private final Object lock = new Object();
    private volatile boolean closed;
    private CompletableFuture<UpdateCheckResult> inFlight;

    public UpdateCheckService(FeedSource feedSource, BuildInfo info, RuntimePackageTypeResolver resolver,
                              Clock clock, Path lastCheckFile, ExecutorService executor,
                              Supplier<String> osArch, BooleanSupplier rosetta) {
        this.feedSource = feedSource;
        this.info = info;
        this.resolver = resolver;
        this.clock = clock;
        this.lastCheckFile = lastCheckFile;
        this.executor = executor;
        this.osArch = osArch;
        this.rosetta = rosetta;
        this.packagePolicy = UpdateDownloadPolicy.production(info.repository());
    }

    /** A single daemon thread named {@code update-check}, as the application uses it. */
    public static ExecutorService newDaemonExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "update-check");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The architecture the JVM reports, e.g. {@code aarch64} or {@code amd64}. */
    public static Supplier<String> systemOsArch() {
        return () -> System.getProperty("os.arch", "");
    }

    /**
     * Detects a JVM running under Rosetta 2 with {@code sysctl -n sysctl.proc_translated}. Only asks on
     * macOS; any failure (no such command, timeout, odd output) counts as "not translated".
     */
    public static BooleanSupplier systemRosettaDetector() {
        return () -> {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (!os.startsWith("mac")) {
                return false;
            }
            Process process = null;
            try {
                process = new ProcessBuilder("sysctl", "-n", "sysctl.proc_translated")
                        .redirectErrorStream(true).start();
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    return false;
                }
                String output = new String(process.getInputStream().readNBytes(16), StandardCharsets.UTF_8).trim();
                return "1".equals(output);
            } catch (IOException | RuntimeException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } finally {
                if (process != null) {
                    process.destroy();
                }
            }
        };
    }

    /**
     * The latest result; {@code null} until the first check finished. Set on the executor thread;
     * listeners run there and must not block.
     */
    public ObservableValue<UpdateCheckResult> result() {
        return result;
    }

    /**
     * Startup check. Does nothing when the preference is off. Within 24 hours of the last successful
     * network check only the cache is evaluated, otherwise the feed is fetched. Returns at once.
     */
    public void checkOnStartup(boolean enabledByPreference) {
        if (enabledByPreference) {
            start(false);
        }
    }

    /**
     * Manual check: ignores the rhythm and always ends in a result. Concurrent calls share one future;
     * the future is cancelled when the service is closed.
     */
    public CompletableFuture<UpdateCheckResult> checkNow() {
        return start(true);
    }

    /**
     * Cancels a running check, drops its result and shuts the executor down. Idempotent and never blocks.
     */
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            if (inFlight != null) {
                inFlight.cancel(false);
                inFlight = null;
            }
        }
        executor.shutdownNow();
    }

    private CompletableFuture<UpdateCheckResult> start(boolean manual) {
        synchronized (lock) {
            if (closed) {
                CompletableFuture<UpdateCheckResult> cancelled = new CompletableFuture<>();
                cancelled.cancel(false);
                return cancelled;
            }
            if (inFlight != null && !inFlight.isDone()) {
                return inFlight;
            }
            CompletableFuture<UpdateCheckResult> future = new CompletableFuture<>();
            inFlight = future;
            try {
                executor.execute(() -> run(future, manual));
            } catch (RejectedExecutionException e) {
                inFlight = null;
                future.cancel(false);
            }
            return future;
        }
    }

    private void run(CompletableFuture<UpdateCheckResult> future, boolean manual) {
        try {
            if (manual && !publish(checkingResult())) {
                return;
            }
            FeedFetchResult fetched = obtain(manual);
            UpdateCheckResult evaluated = evaluate(fetched, manual);
            if (closed) {
                return;
            }
            if (fetched.source() == ResultSource.NETWORK) {
                writeLastCheck();
            }
            if (publish(evaluated)) {
                future.complete(evaluated);
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Update check failed unexpectedly", e);
            UpdateCheckResult failure = failed(PackageType.UNKNOWN, UpdateError.IO, manual);
            if (publish(failure)) {
                future.complete(failure);
            }
        } finally {
            synchronized (lock) {
                if (inFlight == future) {
                    inFlight = null;
                }
            }
            if (!future.isDone()) {
                future.cancel(false);
            }
        }
    }

    /**
     * Publishes unless closed; returns whether the value went out. Runs outside {@code lock} so a slow
     * listener cannot block {@link #close()}. A publish that passed the closed check just before
     * {@code close()} may still land; none starts after {@code close()} has returned.
     */
    private boolean publish(UpdateCheckResult value) {
        if (closed) {
            return false;
        }
        result.set(value);
        return true;
    }

    private UpdateCheckResult checkingResult() {
        return new UpdateCheckResult(UpdateCheckState.CHECKING, ResultSource.NONE,
                ParsedUpdateFeed.empty().information(), null, resolver.resolve(), "", null, true);
    }

    private FeedFetchResult obtain(boolean manual) {
        try {
            if (!manual && withinRhythm()) {
                return feedSource.readCache();
            }
            return feedSource.fetch();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Feed source failed unexpectedly", e);
            return FeedFetchResult.none(UpdateError.IO);
        }
    }

    private boolean withinRhythm() {
        try {
            Instant last = Instant.parse(Files.readString(lastCheckFile, StandardCharsets.UTF_8).trim());
            Duration age = Duration.between(last, clock.instant());
            return !age.isNegative() && age.compareTo(RHYTHM) < 0;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private void writeLastCheck() {
        try {
            Path parent = lastCheckFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(lastCheckFile, clock.instant().toString(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "Could not store the time of the last update check", e);
        }
    }

    private UpdateCheckResult evaluate(FeedFetchResult fetched, boolean manual) {
        PackageType installed = resolver.resolve();
        UpdateError error = fetched.error().orElse(null);
        ResultSource source = fetched.source();
        ParsedUpdateFeed feed = fetched.feed();

        if (source == ResultSource.CACHE && isStale(fetched.cacheTime())) {
            source = ResultSource.NONE;
        }
        if (source == ResultSource.NONE) {
            return failed(installed, error, manual);
        }
        if (feed == null || feed.isEmpty()) {
            return failed(installed, error != null ? error : UpdateError.FEED_INVALID, manual);
        }

        UpdateInformation information = feed.information();
        boolean semantic = information.hasSemanticVersion();
        boolean newer = semantic
                ? UpdateVersionComparator.isNewer(information.getLatestSemanticVersionOnServer(), info.appVersion())
                : information.getLatestVersionNumberOnServer() > installedVersionNumber();
        UpdatePackageInfo selected = null;
        UpdateCheckState state;
        if (!newer) {
            state = UpdateCheckState.UP_TO_DATE;
        } else {
            if (semantic) {
                selected = selectPackage(feed.packages(), installed);
            }
            state = selected != null ? UpdateCheckState.UPDATE_AVAILABLE : UpdateCheckState.HINT_ONLY;
        }
        if (manual && error != null && state == UpdateCheckState.UP_TO_DATE) {
            // The network check failed and only an older cache says "current": that is no answer.
            state = UpdateCheckState.FAILED;
        }
        return new UpdateCheckResult(state, source, information, selected, installed,
                information.getLatestVersionForDisplay(), error, manual);
    }

    private UpdateCheckResult failed(PackageType installed, UpdateError error, boolean manual) {
        return new UpdateCheckResult(UpdateCheckState.FAILED, ResultSource.NONE,
                ParsedUpdateFeed.empty().information(), null, installed, "", error, manual);
    }

    private boolean isStale(Instant cacheTime) {
        return cacheTime == null
                || Duration.between(cacheTime, clock.instant()).compareTo(MAX_CACHE_AGE) > 0;
    }

    /** The installed build as the legacy numeric version of an old feed's {@code <versionNumber>}. */
    private double installedVersionNumber() {
        return legacyVersionNumber(info.appVersion());
    }

    /**
     * Encodes {@code major.minor.patch} like {@code toAppVersionNumber} in {@code website/src/_data/versionInfo.js}:
     * the patch digits are appended to the minor, a zero patch is dropped ({@code 1.50.1} gives 1.501,
     * {@code 1.50.0} gives 1.50). A suffix is ignored; anything unreadable gives 0.
     */
    static double legacyVersionNumber(String version) {
        String[] parts = version.split("-", 2)[0].split("\\.");
        try {
            String patch = parts.length > 2 ? parts[2] : "";
            String fraction = patch.matches("0*") ? parts[1] : parts[1] + patch;
            return Double.parseDouble(parts[0] + "." + fraction);
        } catch (RuntimeException e) {
            return 0.0;
        }
    }

    /**
     * The package for this installation, or {@code null}: it must pass the package policy (type, name,
     * size) and match the machine architecture. A build without the release key offers none, because
     * no {@code SHA256SUMS.txt} could be verified and every download would end in CHECKSUM_MISSING.
     */
    private UpdatePackageInfo selectPackage(List<UpdatePackageInfo> packages, PackageType installed) {
        if (!installed.allowsDownload() || info.releaseKey().isEmpty()) {
            return null;
        }
        String wanted = wantedArchitecture(installed);
        for (UpdatePackageInfo candidate : packages) {
            if (packagePolicy.checkPackage(candidate, installed).isEmpty()
                    && wanted.equals(normalizeArchitecture(candidate.architecture()))
                    && fileNameNamesArchitecture(candidate, wanted)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * A disk image must name its architecture in the file name the way the release assets do
     * ({@code -macos-arm64.dmg}, {@code -macos-x86_64.dmg}, see {@code classifyAsset} in {@code versionInfo.js}),
     * so a feed cannot relabel the image of the other architecture. Other types have one architecture only.
     */
    private static boolean fileNameNamesArchitecture(UpdatePackageInfo candidate, String architecture) {
        if (candidate.packageType() != PackageType.MACOS_DMG) {
            return true;
        }
        return candidate.fileName().endsWith("-" + architecture + PackageType.MACOS_DMG.fileExtension());
    }

    private String wantedArchitecture(PackageType installed) {
        String reported = normalizeArchitecture(osArch.get());
        if (installed == PackageType.MACOS_DMG && !ARCH_ARM64.equals(reported) && translatedByRosetta()) {
            // An x86_64 JVM on Apple silicon runs under Rosetta; the machine wants the native build.
            return ARCH_ARM64;
        }
        return reported;
    }

    private boolean translatedByRosetta() {
        try {
            return rosetta.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String normalizeArchitecture(String architecture) {
        String value = architecture == null ? "" : architecture.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "aarch64", "arm64" -> ARCH_ARM64;
            case "amd64", "x86_64", "x64" -> ARCH_X86_64;
            default -> value;
        };
    }
}
