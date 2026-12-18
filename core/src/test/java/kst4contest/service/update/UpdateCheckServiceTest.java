package kst4contest.service.update;

import kst4contest.service.update.model.UpdateCheckResult;
import kst4contest.model.UpdateInformation;
import kst4contest.service.update.model.FeedFetchResult;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.ParsedUpdateFeed;
import kst4contest.service.update.model.ResultSource;
import kst4contest.service.update.model.UpdateCheckState;
import kst4contest.service.update.model.UpdateError;
import kst4contest.service.update.model.UpdatePackageInfo;
import kst4contest.testing.Await;
import kst4contest.testing.ManualScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateCheckServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @TempDir
    Path dir;

    private final List<ExecutorService> executors = new ArrayList<>();

    @AfterEach
    void shutdownExecutors() {
        executors.forEach(ExecutorService::shutdownNow);
    }

    /** Hand-written feed source: counts calls and returns what the test configured. */
    private static final class FakeFeedSource implements FeedSource {
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger cacheReads = new AtomicInteger();
        volatile FeedFetchResult fetchResult = FeedFetchResult.none(UpdateError.NETWORK);
        volatile FeedFetchResult cacheResult = FeedFetchResult.none(null);
        volatile CountDownLatch fetchGate;
        volatile CountDownLatch fetchEntered = new CountDownLatch(1);
        volatile Thread fetchThread;

        @Override
        public FeedFetchResult fetch() {
            fetches.incrementAndGet();
            fetchThread = Thread.currentThread();
            fetchEntered.countDown();
            CountDownLatch gate = fetchGate;
            if (gate != null) {
                try {
                    gate.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return fetchResult;
        }

        @Override
        public FeedFetchResult readCache() {
            cacheReads.incrementAndGet();
            return cacheResult;
        }
    }

    /** A build with the test release key, so packages can be offered. */
    private static BuildInfo build(String version) {
        return build(version, true);
    }

    private static BuildInfo build(String version, boolean withReleaseKey) {
        Properties p = new Properties();
        p.setProperty("appVersion", version);
        if (withReleaseKey) {
            try {
                p.setProperty("updateReleaseKey", TestSigning.releasePublicKeyBase64().trim());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        return BuildInfo.fromProperties(p);
    }

    private static RuntimePackageTypeResolver typeOf(PackageType type) {
        return new RuntimePackageTypeResolver(
                key -> RuntimePackageTypeResolver.PACKAGE_TYPE_PROPERTY.equals(key) ? type.feedId() : null,
                key -> null,
                path -> false);
    }

    private static ParsedUpdateFeed feed(String semantic, UpdatePackageInfo... packages) {
        UpdateInformation info = new UpdateInformation();
        info.setLatestSemanticVersionOnServer(semantic);
        return new ParsedUpdateFeed(info, List.of(packages));
    }

    private static FeedFetchResult network(ParsedUpdateFeed feed) {
        return new FeedFetchResult(ResultSource.NETWORK, feed, null, NOW);
    }

    private static FeedFetchResult cache(ParsedUpdateFeed feed, Instant time, UpdateError error) {
        return new FeedFetchResult(ResultSource.CACHE, feed, error, time);
    }

    private static UpdatePackageInfo pkg(PackageType type, String arch) {
        String ext = type.fileExtension();
        return new UpdatePackageInfo(type, arch, "KST4Contest-1.50.1-" + type.feedId() + "-" + arch + ext, 1_000_000L);
    }

    private ExecutorService direct() {
        return new java.util.concurrent.AbstractExecutorService() {
            private boolean down;

            @Override
            public void shutdown() {
                down = true;
            }

            @Override
            public List<Runnable> shutdownNow() {
                down = true;
                return List.of();
            }

            @Override
            public boolean isShutdown() {
                return down;
            }

            @Override
            public boolean isTerminated() {
                return down;
            }

            @Override
            public boolean awaitTermination(long timeout, TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
    }

    private UpdateCheckService service(FakeFeedSource source, String version, PackageType type, Clock clock,
                                       ExecutorService executor, String arch, boolean rosetta) {
        return new UpdateCheckService(source, build(version), typeOf(type), clock, dir.resolve("last-check"),
                executor, () -> arch, () -> rosetta);
    }

    private UpdateCheckService service(FakeFeedSource source, String version, PackageType type) {
        return service(source, version, type, Clock.fixed(NOW, ZoneOffset.UTC), direct(), "amd64", false);
    }

    private UpdateCheckResult manual(UpdateCheckService service) throws Exception {
        return service.checkNow().get(10, TimeUnit.SECONDS);
    }

    @Test
    void sameVersionIsUpToDate() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        assertEquals(UpdateCheckState.UP_TO_DATE,
                manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void olderFeedIsUpToDate() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.49.9"));
        assertEquals(UpdateCheckState.UP_TO_DATE,
                manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void newerPatchWithPackageIsAvailableAndSelectsPackage() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo msi = pkg(PackageType.WINDOWS_MSI, "x86_64");
        source.fetchResult = network(feed("1.50.1", msi));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE, result.state());
        assertSame(msi, result.selectedPackage().orElseThrow());
        assertEquals("1.50.1", result.latestVersion());
        assertEquals(ResultSource.NETWORK, result.source());
        assertEquals(PackageType.WINDOWS_MSI, result.installedType());
        assertTrue(result.fromManualCheck());
    }

    @Test
    void tenIsNewerThanNine() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.10", pkg(PackageType.WINDOWS_MSI, "x86_64")));
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE,
                manual(service(source, "1.50.9", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void preReleaseGetsTheFinalButNightlyDoesNot() throws Exception {
        for (String installed : List.of("1.50.0-rc03", "1.50.0-beta-001")) {
            FakeFeedSource source = new FakeFeedSource();
            source.fetchResult = network(feed("1.50.0", pkg(PackageType.WINDOWS_MSI, "x86_64")));
            assertEquals(UpdateCheckState.UPDATE_AVAILABLE,
                    manual(service(source, installed, PackageType.WINDOWS_MSI)).state(), installed);
        }
        for (String installed : List.of("1.50.0-nightly.20261218.abc1234", "1.50.0-git.abc1234", "1.50.0-dev")) {
            FakeFeedSource source = new FakeFeedSource();
            source.fetchResult = network(feed("1.50.0", pkg(PackageType.WINDOWS_MSI, "x86_64")));
            assertEquals(UpdateCheckState.UP_TO_DATE,
                    manual(service(source, installed, PackageType.WINDOWS_MSI)).state(), installed);
            source.fetchResult = network(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")));
            assertEquals(UpdateCheckState.UPDATE_AVAILABLE,
                    manual(service(source, installed, PackageType.WINDOWS_MSI)).state(), installed);
        }
    }

    @Test
    void missingReleaseKeyGivesHintOnlyWithoutPackage() throws Exception {
        // Without the release key no SHA256SUMS.txt can be verified, so a download would
        // always end in CHECKSUM_MISSING: offer the release page only.
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")));
        UpdateCheckService service = new UpdateCheckService(source, build("1.50.0", false),
                typeOf(PackageType.WINDOWS_MSI), Clock.fixed(NOW, ZoneOffset.UTC), dir.resolve("last-check"),
                direct(), () -> "amd64", () -> false);
        UpdateCheckResult result = manual(service);
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());
        assertEquals("1.50.1", result.latestVersion());
    }

    @Test
    void feedWithoutSemanticVersionGivesHintOnly() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdateInformation info = new UpdateInformation();
        info.setLatestVersionNumberOnServer(1.51);
        source.fetchResult = network(new ParsedUpdateFeed(info, List.of()));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());
    }

    @Test
    void legacyFeedNotNewerIsUpToDate() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdateInformation info = new UpdateInformation();
        info.setLatestVersionNumberOnServer(1.44);
        source.fetchResult = network(new ParsedUpdateFeed(info, List.of()));
        assertEquals(UpdateCheckState.UP_TO_DATE,
                manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void packageWithoutSemanticVersionIsHintOnly() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdateInformation info = new UpdateInformation();
        info.setLatestVersionNumberOnServer(1.51);
        source.fetchResult = network(new ParsedUpdateFeed(info, List.of(pkg(PackageType.WINDOWS_MSI, "x86_64"))));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());
    }

    @Test
    void networkOffWithValidCacheGivesCacheSource() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = cache(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")),
                NOW.minus(Duration.ofDays(2)), UpdateError.NETWORK);
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(ResultSource.CACHE, result.source());
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE, result.state());
        assertEquals(UpdateError.NETWORK, result.error().orElseThrow());
    }

    @Test
    void networkOffWithoutCacheGivesNone() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = FeedFetchResult.none(UpdateError.NETWORK);
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(ResultSource.NONE, result.source());
        assertEquals(UpdateCheckState.FAILED, result.state());
        assertEquals(UpdateError.NETWORK, result.error().orElseThrow());
    }

    @Test
    void staleCacheOlderThan14DaysGivesNoIndicator() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = cache(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")),
                NOW.minus(Duration.ofDays(15)), UpdateError.NETWORK);
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.FAILED, result.state());
        assertEquals(ResultSource.NONE, result.source());
        assertTrue(result.selectedPackage().isEmpty());
    }

    @Test
    void cacheExactlyFourteenDaysOldStillCounts() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = cache(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")),
                NOW.minus(Duration.ofDays(14)), UpdateError.NETWORK);
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE,
                manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void startupWithinRhythmReadsOnlyTheCache() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        Files.writeString(dir.resolve("last-check"), NOW.minus(Duration.ofHours(23)).toString());
        source.cacheResult = cache(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")),
                NOW.minus(Duration.ofHours(23)), null);
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        service.checkOnStartup(true);
        assertEquals(0, source.fetches.get());
        assertEquals(1, source.cacheReads.get());
        UpdateCheckResult result = service.result().get();
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE, result.state());
        assertEquals(ResultSource.CACHE, result.source());
        assertFalse(result.fromManualCheck());
    }

    @Test
    void startupAfterRhythmFetchesAndWritesTimestamp() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        Files.writeString(dir.resolve("last-check"), NOW.minus(Duration.ofHours(25)).toString());
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        service.checkOnStartup(true);
        assertEquals(1, source.fetches.get());
        assertEquals(NOW, Instant.parse(Files.readString(dir.resolve("last-check")).trim()));
    }

    @Test
    void startupWithoutTimestampFetches() {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        service(source, "1.50.0", PackageType.WINDOWS_MSI).checkOnStartup(true);
        assertEquals(1, source.fetches.get());
    }

    @Test
    void startupWithGarbageTimestampFetches() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        Files.writeString(dir.resolve("last-check"), "not a time");
        source.fetchResult = network(feed("1.50.0"));
        service(source, "1.50.0", PackageType.WINDOWS_MSI).checkOnStartup(true);
        assertEquals(1, source.fetches.get());
    }

    @Test
    void startupCheckDisabledMakesNoRequest() {
        FakeFeedSource source = new FakeFeedSource();
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        service.checkOnStartup(false);
        assertEquals(0, source.fetches.get());
        assertEquals(0, source.cacheReads.get());
        assertNull(service.result().get());
    }

    @Test
    void manualCheckIgnoresRhythm() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        Files.writeString(dir.resolve("last-check"), NOW.minus(Duration.ofMinutes(5)).toString());
        source.fetchResult = network(feed("1.50.0"));
        manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(1, source.fetches.get());
    }

    @Test
    void lastCheckWrittenOnlyOnSuccess() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        source.fetchResult = FeedFetchResult.none(UpdateError.NETWORK);
        manual(service);
        assertFalse(Files.exists(dir.resolve("last-check")));
        source.fetchResult = cache(feed("1.50.0"), NOW.minus(Duration.ofDays(1)), UpdateError.NETWORK);
        manual(service);
        assertFalse(Files.exists(dir.resolve("last-check")), "a cache fallback is not a successful network check");
        source.fetchResult = network(feed("1.50.0"));
        manual(service);
        assertEquals(NOW, Instant.parse(Files.readString(dir.resolve("last-check")).trim()));
    }

    @Test
    void windowsZipSelectsMsiPackage() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo msi = pkg(PackageType.WINDOWS_MSI, "x86_64");
        source.fetchResult = network(feed("1.50.1", msi, pkg(PackageType.MACOS_DMG, "arm64")));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_ZIP));
        assertEquals(UpdateCheckState.UPDATE_AVAILABLE, result.state());
        assertSame(msi, result.selectedPackage().orElseThrow());
        assertEquals(PackageType.WINDOWS_ZIP, result.installedType());
    }

    @Test
    void macArchitectureIsMatched() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo arm = pkg(PackageType.MACOS_DMG, "arm64");
        UpdatePackageInfo intel = pkg(PackageType.MACOS_DMG, "x86_64");
        source.fetchResult = network(feed("1.50.1", arm, intel));
        assertSame(intel, manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "x86_64", false)).selectedPackage().orElseThrow());
        assertSame(arm, manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "aarch64", false)).selectedPackage().orElseThrow());
    }

    @Test
    void macPackageMustCarryItsArchitectureInTheFileName() throws Exception {
        // A feed that labels the Intel build as arm64 must not get it installed on Apple silicon.
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo swapped = new UpdatePackageInfo(PackageType.MACOS_DMG, "arm64",
                "KST4Contest-v1.50.1-macos-x86_64.dmg", 1_000_000L);
        source.fetchResult = network(feed("1.50.1", swapped));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "aarch64", false));
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());

        UpdatePackageInfo unlabelled = new UpdatePackageInfo(PackageType.MACOS_DMG, "arm64",
                "KST4Contest-v1.50.1-macos.dmg", 1_000_000L);
        source.fetchResult = network(feed("1.50.1", unlabelled));
        assertTrue(manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "aarch64", false)).selectedPackage().isEmpty());

        UpdatePackageInfo proper = new UpdatePackageInfo(PackageType.MACOS_DMG, "arm64",
                "KST4Contest-v1.50.1-macos-arm64.dmg", 1_000_000L);
        source.fetchResult = network(feed("1.50.1", proper));
        assertSame(proper, manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "aarch64", false)).selectedPackage().orElseThrow());
    }

    @Test
    void legacyNumericComparisonCountsThePatch() throws Exception {
        // versionInfo.js encodes 1.50.1 as 1.501 and 1.50.0 as 1.50; the installed side must match.
        FakeFeedSource source = new FakeFeedSource();
        UpdateInformation info = new UpdateInformation();
        info.setLatestVersionNumberOnServer(1.501);
        source.fetchResult = network(new ParsedUpdateFeed(info, List.of()));
        assertEquals(UpdateCheckState.UP_TO_DATE, manual(service(source, "1.50.1", PackageType.WINDOWS_MSI)).state());
        assertEquals(UpdateCheckState.UP_TO_DATE, manual(service(source, "1.50.2", PackageType.WINDOWS_MSI)).state());
        assertEquals(UpdateCheckState.HINT_ONLY, manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());

        info.setLatestVersionNumberOnServer(1.50);
        assertEquals(UpdateCheckState.UP_TO_DATE, manual(service(source, "1.50.0", PackageType.WINDOWS_MSI)).state());
        assertEquals(UpdateCheckState.UP_TO_DATE,
                manual(service(source, "1.50.0-rc03", PackageType.WINDOWS_MSI)).state());
    }

    @Test
    void installedVersionNumberUsesTheWebsiteEncoding() {
        assertEquals(1.50, UpdateCheckService.legacyVersionNumber("1.50.0"), 1e-9);
        assertEquals(1.501, UpdateCheckService.legacyVersionNumber("1.50.1"), 1e-9);
        assertEquals(1.411, UpdateCheckService.legacyVersionNumber("1.41.1"), 1e-9);
        assertEquals(1.5010, UpdateCheckService.legacyVersionNumber("1.50.10"), 1e-9);
        assertEquals(1.501, UpdateCheckService.legacyVersionNumber("1.50.1-rc03"), 1e-9);
        assertEquals(0.0, UpdateCheckService.legacyVersionNumber("garbage"), 1e-9);
    }

    @Test
    void rosettaSelectsArm64() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo arm = pkg(PackageType.MACOS_DMG, "arm64");
        UpdatePackageInfo intel = pkg(PackageType.MACOS_DMG, "x86_64");
        source.fetchResult = network(feed("1.50.1", intel, arm));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.MACOS_DMG,
                Clock.fixed(NOW, ZoneOffset.UTC), direct(), "x86_64", true));
        assertSame(arm, result.selectedPackage().orElseThrow());
    }

    @Test
    void missingPackageForDownloadableTypeIsHintOnly() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.1", pkg(PackageType.MACOS_DMG, "arm64")));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());
    }

    @Test
    void unknownAndHintTypesGetNoPackage() throws Exception {
        for (PackageType type : List.of(PackageType.UNKNOWN, PackageType.FLATPAK, PackageType.LINUX_DEB)) {
            FakeFeedSource source = new FakeFeedSource();
            source.fetchResult = network(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")));
            UpdateCheckResult result = manual(service(source, "1.50.0", type));
            assertEquals(UpdateCheckState.HINT_ONLY, result.state(), type.name());
            assertTrue(result.selectedPackage().isEmpty(), type.name());
        }
    }

    @Test
    void oversizedPackageIsNotSelected() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        UpdatePackageInfo huge = new UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", "a.msi", 1L << 30);
        source.fetchResult = network(feed("1.50.1", huge));
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.HINT_ONLY, result.state());
        assertTrue(result.selectedPackage().isEmpty());
    }

    @Test
    void sourceOrderIsLeftToTheFeedSourceAndNetworkErrorOnManualCheckIsFailedWhenCacheIsCurrent()
            throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = cache(feed("1.50.0"), NOW.minus(Duration.ofDays(1)), UpdateError.TIMEOUT);
        UpdateCheckResult result = manual(service(source, "1.50.0", PackageType.WINDOWS_MSI));
        assertEquals(UpdateCheckState.FAILED, result.state());
        assertEquals(UpdateError.TIMEOUT, result.error().orElseThrow());
    }

    @Test
    void resultIsPublishedOnTheExecutorThreadNotTheCaller() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        AtomicReference<Thread> listenerThread = new AtomicReference<>();
        service.result().addListener(r -> {
            if (r.state() != UpdateCheckState.CHECKING) {
                listenerThread.set(Thread.currentThread());
            }
        });
        manual(service);
        assertEquals("manual-scheduler", listenerThread.get().getName());
        assertEquals("manual-scheduler", source.fetchThread.getName());
    }

    @Test
    void manualCheckPublishesCheckingFirst() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        List<UpdateCheckState> seen = new ArrayList<>();
        service.result().addListener(r -> seen.add(r.state()));
        manual(service);
        assertEquals(List.of(UpdateCheckState.CHECKING, UpdateCheckState.UP_TO_DATE), seen);
    }

    @Test
    void concurrentManualChecksShareOneFetch() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchGate = new CountDownLatch(1);
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        CompletableFuture<UpdateCheckResult> first = service.checkNow();
        assertTrue(source.fetchEntered.await(10, TimeUnit.SECONDS));
        CompletableFuture<UpdateCheckResult> second = service.checkNow();
        assertSame(first, second);
        source.fetchGate.countDown();
        assertSame(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        assertEquals(1, source.fetches.get());
        // After completion a new check starts a new fetch.
        service.checkNow().get(10, TimeUnit.SECONDS);
        assertEquals(2, source.fetches.get());
    }

    @Test
    void startupCheckWhileCheckRunsAttachesInsteadOfFetchingAgain() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchGate = new CountDownLatch(1);
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        CompletableFuture<UpdateCheckResult> first = service.checkNow();
        assertTrue(source.fetchEntered.await(10, TimeUnit.SECONDS));
        service.checkOnStartup(true);
        source.fetchGate.countDown();
        first.get(10, TimeUnit.SECONDS);
        assertEquals(1, source.fetches.get());
    }

    @Test
    void resultAfterCloseIsDropped() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchGate = new CountDownLatch(1);
        source.fetchResult = network(feed("1.50.1", pkg(PackageType.WINDOWS_MSI, "x86_64")));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        List<UpdateCheckState> seen = new ArrayList<>();
        service.result().addListener(r -> seen.add(r.state()));
        CompletableFuture<UpdateCheckResult> future = service.checkNow();
        assertTrue(source.fetchEntered.await(10, TimeUnit.SECONDS));
        service.close();
        source.fetchGate.countDown();
        Await.awaitUntil(Duration.ofSeconds(10), future::isDone);
        assertTrue(future.isCancelled());
        assertEquals(List.of(UpdateCheckState.CHECKING), seen);
        assertEquals(UpdateCheckState.CHECKING, service.result().get().state());
        assertFalse(Files.exists(dir.resolve("last-check")), "a dropped result writes no timestamp");
    }

    @Test
    void closeIsIdempotentAndDoesNotBlock() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchGate = new CountDownLatch(1);
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        service.checkNow();
        assertTrue(source.fetchEntered.await(10, TimeUnit.SECONDS));
        long start = System.nanoTime();
        service.close();
        service.close();
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 2, "close() must not wait for the fetch");
        assertTrue(scheduler.isShutdown());
    }

    @Test
    void checksAfterCloseDoNothing() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI);
        service.close();
        service.checkOnStartup(true);
        CompletableFuture<UpdateCheckResult> future = service.checkNow();
        assertTrue(future.isDone());
        assertEquals(0, source.fetches.get());
        assertNull(service.result().get());
    }

    @Test
    void unexpectedFailureInTheFeedSourceBecomesFailedNotAHang() throws Exception {
        FeedSource broken = new FeedSource() {
            @Override
            public FeedFetchResult fetch() {
                throw new IllegalStateException("boom");
            }

            @Override
            public FeedFetchResult readCache() {
                throw new IllegalStateException("boom");
            }
        };
        UpdateCheckService service = new UpdateCheckService(broken, build("1.50.0"), typeOf(PackageType.WINDOWS_MSI),
                Clock.fixed(NOW, ZoneOffset.UTC), dir.resolve("last-check"), direct(), () -> "amd64", () -> false);
        UpdateCheckResult result = manual(service);
        assertEquals(UpdateCheckState.FAILED, result.state());
        assertEquals(UpdateError.IO, result.error().orElseThrow());
    }

    @Test
    void lastCheckWriteFailureDoesNotFailTheCheck() throws IOException {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        Path blocker = dir.resolve("blocker");
        Files.writeString(blocker, "file, not a directory");
        UpdateCheckService service = new UpdateCheckService(source, build("1.50.0"), typeOf(PackageType.WINDOWS_MSI),
                Clock.fixed(NOW, ZoneOffset.UTC), blocker.resolve("last-check"), direct(), () -> "amd64", () -> false);
        service.checkOnStartup(true);
        assertEquals(UpdateCheckState.UP_TO_DATE, service.result().get().state());
    }

    @Test
    void failureInsideEvaluationPublishesFailedInsteadOfStayingChecking() throws Exception {
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        AtomicInteger resolves = new AtomicInteger();
        RuntimePackageTypeResolver flaky = new RuntimePackageTypeResolver(key -> {
            if (resolves.incrementAndGet() > 1) {
                throw new IllegalStateException("boom");
            }
            return PackageType.WINDOWS_MSI.feedId();
        }, key -> null, path -> false);
        UpdateCheckService service = new UpdateCheckService(source, build("1.50.0"), flaky,
                Clock.fixed(NOW, ZoneOffset.UTC), dir.resolve("last-check"), direct(), () -> "amd64", () -> false);
        UpdateCheckResult result = manual(service);
        assertEquals(UpdateCheckState.FAILED, result.state());
        assertEquals(UpdateError.IO, result.error().orElseThrow());
        assertEquals(UpdateCheckState.FAILED, service.result().get().state());
    }

    @Test
    void closeReturnsPromptlyWhileAListenerBlocks() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        executors.add(scheduler);
        FakeFeedSource source = new FakeFeedSource();
        source.fetchResult = network(feed("1.50.0"));
        UpdateCheckService service = service(source, "1.50.0", PackageType.WINDOWS_MSI,
                Clock.fixed(NOW, ZoneOffset.UTC), scheduler, "amd64", false);
        CountDownLatch inListener = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        service.result().addListener(r -> {
            inListener.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        service.checkNow();
        assertTrue(inListener.await(10, TimeUnit.SECONDS));
        long start = System.nanoTime();
        service.close();
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 2, "close() must not wait for a listener");
        release.countDown();
    }
}
