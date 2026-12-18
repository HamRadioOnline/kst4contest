package kst4contest.service.update;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kst4contest.service.update.model.DownloadProgress;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.UpdateDownloadResult;
import kst4contest.service.update.model.UpdateError;
import kst4contest.service.update.model.UpdatePackageInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UpdateDownloadServiceTest {

    private static final String REPO = "HamRadioOnline/kst4contest";
    private static final String VERSION = "1.50.0";
    private static final String FILE = "KST4Contest-1.50.0.msi";
    private static final String BASE = "/" + REPO + "/releases/download/v" + VERSION + "/";
    private static final String PKG_PATH = BASE + FILE;
    private static final String SUMS_PATH = BASE + "SHA256SUMS.txt";
    private static final String SIG_PATH = BASE + "SHA256SUMS.txt.sig";

    /** What the test server answers for one path. */
    private interface Handler {
        void handle(HttpExchange ex) throws Exception;
    }

    @TempDir
    Path dir;

    private HttpServer server;
    private ExecutorService serverPool;
    private ExecutorService executor;
    private final Map<String, Handler> handlers = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private int port;
    private UpdateStorage storage;
    private Path updates;
    private byte[] payload;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/", ex -> {
            requests.add(ex.getRequestURI().getPath());
            Handler h = handlers.get(ex.getRequestURI().getPath());
            try {
                if (h == null) {
                    ex.sendResponseHeaders(404, -1);
                } else {
                    h.handle(ex);
                }
            } catch (IOException ignored) {
                // client gave up
            } catch (Exception e) {
                // test server only
            } finally {
                ex.close();
            }
        });
        serverPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "test-http");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverPool);
        server.start();
        executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "test-download");
            t.setDaemon(true);
            return t;
        });
        updates = dir.resolve("updates");
        storage = new UpdateStorage(updates, Clock.systemUTC());
        payload = new byte[300_000];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i * 31 + 7);
        }
    }

    @AfterEach
    void stop() {
        server.stop(0);
        serverPool.shutdownNow();
        executor.shutdownNow();
    }

    // ---- helpers ----

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static void reply(HttpExchange ex, int status, byte[] body) throws IOException {
        if (body.length == 0) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        ex.sendResponseHeaders(status, body.length);
        ex.getResponseBody().write(body);
    }

    private void serve(String path, byte[] body) {
        handlers.put(path, ex -> reply(ex, 200, body));
    }

    private void serveSums(byte[] sums) throws Exception {
        serve(SUMS_PATH, sums);
        serve(SIG_PATH, bytes(TestSigning.sign(sums, TestSigning.RELEASE_KEY)));
    }

    private static String sumsLine(String sha, String name) {
        return sha + "  " + name + "\n";
    }

    private void serveGood() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(sumsLine("0".repeat(64), "other.msi") + sumsLine(hex(payload), FILE)));
    }

    private UpdateHttp http(Duration stall) {
        return new UpdateHttp(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", port), "KST4Contest/1.50.0-test", stall);
    }

    private UpdateDownloadService service(Duration stall, Duration total, PublicKey key, UpdateStorage st) {
        UpdateDownloadPolicy policy = UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", port);
        return new UpdateDownloadService(http(stall), policy, key,
                (version, name) -> URI.create("http://127.0.0.1:" + port + "/" + REPO + "/releases/download/v"
                        + version + "/" + name),
                st, executor, Clock.systemUTC(), Duration.ofSeconds(5), total);
    }

    private UpdateDownloadService service() throws Exception {
        return service(Duration.ofSeconds(5), Duration.ofMinutes(5), TestSigning.releaseKey(), storage);
    }

    private UpdatePackageInfo pkg(long size) {
        return new UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", FILE, size);
    }

    private UpdateDownloadResult run(UpdateDownloadService s) throws Exception {
        return s.download(pkg(payload.length), VERSION).get(20, TimeUnit.SECONDS);
    }

    private long packageRequests() {
        return requests.stream().filter(PKG_PATH::equals).count();
    }

    private List<String> leftovers() throws IOException {
        if (!Files.isDirectory(updates)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(updates)) {
            List<String> names = new ArrayList<>();
            s.map(p -> p.getFileName().toString()).filter(n -> !n.equals(".lock")).forEach(names::add);
            return names;
        }
    }

    private void assertFailed(UpdateError expected, UpdateDownloadResult r) throws IOException {
        assertFalse(r.ok(), "download must fail");
        assertEquals(Optional.of(expected), r.error());
        assertTrue(r.file().isEmpty());
        assertEquals(List.of(), leftovers(), "no target and no temp file");
    }

    // ---- success ----

    @Test
    void matchingHashDeliversIdenticalBytes() throws Exception {
        serveGood();
        UpdateDownloadResult r = run(service());
        assertTrue(r.ok(), () -> "error " + r.error());
        assertEquals(storage.target(FILE), r.file().orElseThrow());
        assertArrayEquals(payload, Files.readAllBytes(r.file().orElseThrow()));
        assertEquals(hex(payload), r.sha256().orElseThrow());
        assertEquals(List.of(FILE), leftovers());
    }

    @Test
    void sha256OfFile() throws Exception {
        Path f = Files.write(dir.resolve("f.bin"), payload);
        assertEquals(hex(payload), UpdateDownloadService.sha256(f));
    }

    @Test
    void expectedSha256ReadsTheVerifiedLine() throws Exception {
        serveGood();
        assertEquals(Optional.of(hex(payload)), service().expectedSha256(VERSION, FILE));
        assertEquals(Optional.of("0".repeat(64)), service().expectedSha256(VERSION, "other.msi"));
        assertEquals(Optional.empty(), service().expectedSha256(VERSION, "absent.msi"));
    }

    // ---- checksum list ----

    @Test
    void hashMismatchDeletesTempAndCreatesNoTarget() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(sumsLine("a".repeat(64), FILE)));
        assertFailed(UpdateError.CHECKSUM_MISMATCH, run(service()));
    }

    @Test
    void missingSumsFileBlocksTheDownload() throws Exception {
        serve(PKG_PATH, payload);
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
        assertEquals(0, packageRequests());
    }

    @Test
    void missingSignatureBlocksTheDownload() throws Exception {
        serve(PKG_PATH, payload);
        serve(SUMS_PATH, bytes(sumsLine(hex(payload), FILE)));
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
        assertEquals(0, packageRequests());
    }

    @Test
    void wronglySignedSumsBlockTheDownload() throws Exception {
        serve(PKG_PATH, payload);
        byte[] sums = bytes(sumsLine(hex(payload), FILE));
        serve(SUMS_PATH, sums);
        serve(SIG_PATH, bytes(TestSigning.sign(sums, TestSigning.FEED_KEY)));
        assertFailed(UpdateError.SIGNATURE, run(service()));
        assertEquals(0, packageRequests());
    }

    @Test
    void tamperedSumsBlockTheDownload() throws Exception {
        serve(PKG_PATH, payload);
        byte[] signed = bytes(sumsLine("b".repeat(64), FILE));
        serve(SUMS_PATH, bytes(sumsLine(hex(payload), FILE)));
        serve(SIG_PATH, bytes(TestSigning.sign(signed, TestSigning.RELEASE_KEY)));
        assertFailed(UpdateError.SIGNATURE, run(service()));
        assertEquals(0, packageRequests());
    }

    @Test
    void missingReleaseKeyGivesChecksumMissing() throws Exception {
        serveGood();
        UpdateDownloadService s = service(Duration.ofSeconds(5), Duration.ofMinutes(5), null, storage);
        assertFailed(UpdateError.CHECKSUM_MISSING, run(s));
        assertEquals(List.of(), requests, "no request without a key to verify with");
        assertEquals(Optional.empty(), s.expectedSha256(VERSION, FILE));
    }

    @Test
    void sumsLineForOtherFileIgnored() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(sumsLine(hex(payload), "other.msi") + sumsLine(hex(payload), FILE + ".bak")));
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
        assertEquals(0, packageRequests());
    }

    @Test
    void conflictingSumsLinesForTheFileAreRejected() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(sumsLine(hex(payload), FILE) + sumsLine("c".repeat(64), FILE)));
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
    }

    @Test
    void binaryMarkerAndUpperCaseHashAreAccepted() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(hex(payload).toUpperCase() + " *" + FILE + "\r\n"));
        assertTrue(run(service()).ok());
    }

    @Test
    void malformedLineInTheSumsRejectsTheWholeList() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes(sumsLine(hex(payload), FILE) + "this is not a checksum line\n"));
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
        assertEquals(0, packageRequests());
        assertEquals(Optional.empty(), service().expectedSha256(VERSION, FILE));
    }

    @Test
    void shortHashLineRejectsTheWholeList() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes("abc  other.msi\n" + sumsLine(hex(payload), FILE)));
        assertFailed(UpdateError.CHECKSUM_MISSING, run(service()));
    }

    @Test
    void blankLinesInTheSumsAreAllowed() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(bytes("\n" + sumsLine(hex(payload), FILE) + "\r\n\n"));
        assertTrue(run(service()).ok());
    }

    @Test
    void oversizedSumsAreRejected() throws Exception {
        serve(PKG_PATH, payload);
        serveSums(new byte[(int) UpdateLimits.MAX_CHECKSUMS_BYTES + 1]);
        assertFailed(UpdateError.TOO_LARGE, run(service()));
        assertEquals(0, packageRequests());
    }

    // ---- package transfer ----

    @Test
    void non2xxPackageDeletesTemp() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        handlers.put(PKG_PATH, ex -> reply(ex, 500, new byte[0]));
        assertFailed(UpdateError.HTTP_STATUS, run(service()));
    }

    @Test
    void moreBytesThanAnnouncedAbort() throws Exception {
        serveGood();
        UpdateDownloadResult r = service().download(pkg(payload.length - 10), VERSION).get(20, TimeUnit.SECONDS);
        assertFailed(UpdateError.TOO_LARGE, r);
    }

    @Test
    void fewerBytesThanAnnouncedFail() throws Exception {
        serveGood();
        UpdateDownloadResult r = service().download(pkg(payload.length + 10), VERSION).get(20, TimeUnit.SECONDS);
        assertFailed(UpdateError.CHECKSUM_MISMATCH, r);
    }

    @Test
    void stallAborts() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        handlers.put(PKG_PATH, ex -> {
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload, 0, 1000);
            ex.getResponseBody().flush();
            Thread.sleep(3000);
        });
        UpdateDownloadService s = service(Duration.ofMillis(400), Duration.ofMinutes(5), TestSigning.releaseKey(),
                storage);
        assertFailed(UpdateError.TIMEOUT, run(s));
    }

    @Test
    void totalTimeAbortsASlowTrickle() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        handlers.put(PKG_PATH, ex -> {
            ex.sendResponseHeaders(200, payload.length);
            for (int i = 0; i < 100; i++) {
                ex.getResponseBody().write(payload, i, 1);
                ex.getResponseBody().flush();
                Thread.sleep(50);
            }
        });
        UpdateDownloadService s = service(Duration.ofSeconds(5), Duration.ofMillis(300), TestSigning.releaseKey(),
                storage);
        assertFailed(UpdateError.TIMEOUT, run(s));
    }

    @Test
    void userCancelDeletesTempAndReportsCancelled() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        CountDownLatch started = new CountDownLatch(1);
        handlers.put(PKG_PATH, ex -> {
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload, 0, 20_000);
            ex.getResponseBody().flush();
            started.countDown();
            Thread.sleep(10_000);
        });
        UpdateDownloadService s = service();
        var future = s.download(pkg(payload.length), VERSION);
        assertTrue(started.await(10, TimeUnit.SECONDS));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (s.progress().get().received() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        s.cancel();
        assertFailed(UpdateError.CANCELLED, future.get(10, TimeUnit.SECONDS));
    }

    @Test
    void cancelOnlyFlagsAndLeavesTheStreamCloseToAnotherThread() throws Exception {
        // cancel() is called on the event thread; closing an HTTP body stream is no business of that thread.
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        CountDownLatch started = new CountDownLatch(1);
        handlers.put(PKG_PATH, ex -> {
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload, 0, 20_000);
            ex.getResponseBody().flush();
            started.countDown();
            Thread.sleep(10_000);
        });
        UpdateDownloadService s = service();
        List<Runnable> closes = new CopyOnWriteArrayList<>();
        s.setStreamCloser(closes::add);
        var future = s.download(pkg(payload.length), VERSION);
        assertTrue(started.await(10, TimeUnit.SECONDS));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (s.progress().get().received() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        Thread caller = Thread.currentThread();
        s.cancel();
        assertEquals(1, closes.size(), "the close is handed over, not run by the caller");
        Thread.sleep(300);
        assertFalse(future.isDone(), "the blocked read ends only when the handed-over close runs");
        closes.get(0).run();
        assertFailed(UpdateError.CANCELLED, future.get(10, TimeUnit.SECONDS));
        assertTrue(caller.isAlive());
    }

    @Test
    void cancelDuringHashingOfAnExistingFileIsNoSuccess() throws Exception {
        serveGood();
        Files.createDirectories(updates);
        Files.write(storage.target(FILE), payload);
        UpdateDownloadService s = service();
        s.setAfterVerificationHook(s::cancel);
        UpdateDownloadResult r = run(s);
        assertFalse(r.ok());
        assertEquals(Optional.of(UpdateError.CANCELLED), r.error());
    }

    @Test
    void cancelAfterVerificationMovesNothingIntoPlace() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        s.setAfterVerificationHook(s::cancel);
        assertFailed(UpdateError.CANCELLED, run(s));
        assertFalse(Files.exists(storage.target(FILE)));
    }

    @Test
    void aCancelAfterTheSuccessIsFixedIsANoOpAndSaysSo() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        java.util.concurrent.atomic.AtomicReference<Boolean> cancelled = new java.util.concurrent.atomic.AtomicReference<>();
        // The window between the final decision and the end of the run: a cancel here comes too late.
        s.setAfterOutcomeHook(() -> cancelled.set(s.cancel()));
        UpdateDownloadResult r = run(s);
        assertTrue(r.ok(), "the success was decided first");
        assertEquals(Boolean.FALSE, cancelled.get(), "a cancel that changed nothing must not claim it cancelled");
        assertTrue(Files.exists(storage.target(FILE)));
    }

    @Test
    void aRejectedRunSettlesLikeAnyOtherAndACancelThatWonIsReported() throws Exception {
        serveGood();
        java.util.concurrent.atomic.AtomicReference<UpdateDownloadService> service =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Boolean> cancelled = new java.util.concurrent.atomic.AtomicReference<>();
        // The executor refuses the run; a cancel arrives in that very moment.
        java.util.concurrent.ThreadPoolExecutor refusing = new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 0, TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(),
                (task, pool) -> {
                    cancelled.set(service.get().cancel());
                    throw new java.util.concurrent.RejectedExecutionException("shut down");
                });
        refusing.shutdown();
        UpdateDownloadPolicy policy = UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", port);
        service.set(new UpdateDownloadService(http(Duration.ofSeconds(5)), policy, TestSigning.releaseKey(),
                (version, name) -> URI.create("http://127.0.0.1:" + port + "/" + REPO + "/releases/download/v"
                        + version + "/" + name),
                storage, refusing, Clock.systemUTC(), Duration.ofSeconds(5), Duration.ofMinutes(5)));

        UpdateDownloadResult r = service.get().download(pkg(payload.length), VERSION).get(10, TimeUnit.SECONDS);
        assertEquals(Boolean.TRUE, cancelled.get());
        assertFailed(UpdateError.CANCELLED, r);
        assertFalse(service.get().cancel(), "the rejected run is no longer active");
    }

    @Test
    void cancelWithoutDownloadDoesNothing() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        s.cancel();
        assertTrue(run(s).ok());
    }

    @Test
    void cancelRightAfterDownloadCallIsHonoured() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        var future = s.download(pkg(payload.length), VERSION);
        s.cancel();
        assertFailed(UpdateError.CANCELLED, future.get(10, TimeUnit.SECONDS));
    }

    // ---- existing file, lock ----

    @Test
    void existingValidFileProducesNoPackageRequest() throws Exception {
        serveGood();
        Files.createDirectories(updates);
        Files.write(storage.target(FILE), payload);
        UpdateDownloadResult r = run(service());
        assertTrue(r.ok());
        assertEquals(0, packageRequests());
        assertEquals(hex(payload), r.sha256().orElseThrow());
        assertEquals(List.of(FILE), leftovers());
    }

    @Test
    void existingFileWithWrongContentIsReplaced() throws Exception {
        serveGood();
        Files.createDirectories(updates);
        byte[] stale = payload.clone();
        stale[5] ^= 1;
        Files.write(storage.target(FILE), stale);
        UpdateDownloadResult r = run(service());
        assertTrue(r.ok());
        assertEquals(1, packageRequests());
        assertArrayEquals(payload, Files.readAllBytes(storage.target(FILE)));
    }

    @Test
    void existingSymlinkIsNotUsed() throws Exception {
        serveGood();
        Files.createDirectories(updates);
        Path outside = Files.write(dir.resolve("outside.bin"), payload);
        try {
            Files.createSymbolicLink(storage.target(FILE), outside);
        } catch (UnsupportedOperationException | IOException e) {
            assumeTrue(false, "symbolic links not available");
        }
        UpdateDownloadResult r = run(service());
        assertTrue(r.ok());
        assertEquals(1, packageRequests(), "a link must not stand in for the package");
        assertTrue(UpdateStorage.isRegularNonLink(storage.target(FILE)));
        assertArrayEquals(payload, Files.readAllBytes(outside));
    }

    @Test
    void secondInstanceWhileLockedDoesNotStart() throws Exception {
        serveGood();
        UpdateStorage other = new UpdateStorage(updates, Clock.systemUTC());
        var held = other.tryLock().orElseThrow();
        try {
            assertFailed(UpdateError.BUSY, run(service()));
            assertEquals(List.of(), requests);
        } finally {
            held.close();
        }
    }

    @Test
    void secondConcurrentDownloadOnTheSameServiceIsBusy() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        CountDownLatch started = new CountDownLatch(1);
        handlers.put(PKG_PATH, ex -> {
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload, 0, 100);
            ex.getResponseBody().flush();
            started.countDown();
            Thread.sleep(10_000);
        });
        UpdateDownloadService s = service();
        var first = s.download(pkg(payload.length), VERSION);
        assertTrue(started.await(10, TimeUnit.SECONDS));
        UpdateDownloadResult second = s.download(pkg(payload.length), VERSION).get(5, TimeUnit.SECONDS);
        assertEquals(Optional.of(UpdateError.BUSY), second.error());
        s.cancel();
        assertEquals(Optional.of(UpdateError.CANCELLED), first.get(10, TimeUnit.SECONDS).error());
    }

    // ---- policy ----

    @Test
    void redirectToForeignHostAborts() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        handlers.put(PKG_PATH, ex -> {
            ex.getResponseHeaders().add("Location", "http://evil.example/x");
            ex.sendResponseHeaders(302, -1);
        });
        assertFailed(UpdateError.POLICY, run(service()));
    }

    @Test
    void redirectToForeignRepositoryAborts() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        handlers.put(PKG_PATH, ex -> {
            ex.getResponseHeaders().add("Location", "/Evil/repo/releases/download/v1.50.0/" + FILE);
            ex.sendResponseHeaders(302, -1);
        });
        assertFailed(UpdateError.POLICY, run(service()));
    }

    @Test
    void redirectFollowedWithinTheRepository() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        String other = "/" + REPO + "/releases/download/v" + VERSION + "/moved";
        handlers.put(PKG_PATH, ex -> {
            ex.getResponseHeaders().add("Location", other);
            ex.sendResponseHeaders(302, -1);
        });
        serve(other, payload);
        assertTrue(run(service()).ok());
    }

    @Test
    void moreThanFiveRedirectsAbort() throws Exception {
        serveSums(bytes(sumsLine(hex(payload), FILE)));
        String prefix = "/" + REPO + "/releases/download/v" + VERSION + "/hop";
        handlers.put(PKG_PATH, ex -> {
            ex.getResponseHeaders().add("Location", prefix + "0");
            ex.sendResponseHeaders(302, -1);
        });
        for (int i = 0; i < 10; i++) {
            String next = prefix + (i + 1);
            handlers.put(prefix + i, ex -> {
                ex.getResponseHeaders().add("Location", next);
                ex.sendResponseHeaders(302, -1);
            });
        }
        assertFailed(UpdateError.POLICY, run(service()));
    }

    @Test
    void badAnnouncementIsRejectedBeforeAnyRequest() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        UpdatePackageInfo badName = new UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", "../evil.msi", 100);
        UpdatePackageInfo badSize = new UpdatePackageInfo(PackageType.WINDOWS_MSI, "x86_64", FILE, 0);
        UpdatePackageInfo noDownload = new UpdatePackageInfo(PackageType.FLATPAK, "x86_64", FILE, 100);
        for (UpdatePackageInfo p : List.of(badName, badSize, noDownload)) {
            UpdateDownloadResult r = s.download(p, VERSION).get(5, TimeUnit.SECONDS);
            assertEquals(Optional.of(UpdateError.POLICY), r.error());
        }
        assertEquals(Optional.of(UpdateError.POLICY),
                s.download(pkg(100), "1.50.0/../x").get(5, TimeUnit.SECONDS).error());
        assertEquals(List.of(), requests);
    }

    // ---- disk, progress ----

    @Test
    void insufficientDiskSpaceFailsBeforeTheTransfer() throws Exception {
        serveGood();
        UpdateStorage tight = new UpdateStorage(updates, Clock.systemUTC()) {
            @Override
            long usableSpace() {
                return payload.length + 50L * 1024 * 1024;
            }
        };
        UpdateDownloadResult r = run(service(Duration.ofSeconds(5), Duration.ofMinutes(5),
                TestSigning.releaseKey(), tight));
        assertFailed(UpdateError.DISK_SPACE, r);
        assertEquals(0, packageRequests());
    }

    @Test
    void progressIsMonotoneUpToTheTotalAndSetOncePerPercent() throws Exception {
        serveGood();
        UpdateDownloadService s = service();
        List<DownloadProgress> seen = new CopyOnWriteArrayList<>();
        s.progress().addListener(p -> {
            if (p != null) {
                seen.add(p);
            }
        });
        assertTrue(run(s).ok());
        assertFalse(seen.isEmpty());
        long last = -1;
        for (DownloadProgress p : seen) {
            assertEquals(payload.length, p.total());
            assertTrue(p.received() >= last, "monotone");
            last = p.received();
        }
        assertEquals(payload.length, last);
        long distinctPercents = seen.stream().mapToLong(p -> p.received() * 100 / p.total()).distinct().count();
        assertEquals(distinctPercents, seen.size(), "at most one update per percent");
        assertTrue(seen.size() <= 101);
    }
}
