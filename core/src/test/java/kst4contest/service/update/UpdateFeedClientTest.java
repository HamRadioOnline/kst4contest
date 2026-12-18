package kst4contest.service.update;

import com.sun.net.httpserver.HttpServer;
import kst4contest.service.update.model.FeedFetchResult;
import kst4contest.service.update.model.ResultSource;
import kst4contest.service.update.model.UpdateError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateFeedClientTest {

    private static final String REPO = "HamRadioOnline/kst4contest";
    private static final String WEB = "/web/feed.xml";
    private static final String FALLBACK = "/fallback/feed.xml";

    private static final class Reply {
        final int status;
        final byte[] body;
        final long delayMillis;
        /** Pause after the headers were sent and flushed, before the body. */
        final long bodyStallMillis;

        Reply(int status, byte[] body, long delayMillis) {
            this(status, body, delayMillis, 0);
        }

        Reply(int status, byte[] body, long delayMillis, long bodyStallMillis) {
            this.status = status;
            this.body = body;
            this.delayMillis = delayMillis;
            this.bodyStallMillis = bodyStallMillis;
        }
    }

    @TempDir
    Path dir;

    private HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
    private Path cache;
    private UpdateHttp http;
    private int port;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/", ex -> {
            requests.incrementAndGet();
            Reply r = replies.get(ex.getRequestURI().getPath());
            if (r == null) {
                ex.sendResponseHeaders(404, -1);
            } else {
                if (r.delayMillis > 0) {
                    try {
                        Thread.sleep(r.delayMillis);
                    } catch (InterruptedException ignored) {
                        // client gave up
                    }
                }
                try {
                    ex.sendResponseHeaders(r.status, r.body.length == 0 ? -1 : r.body.length);
                    if (r.body.length > 0) {
                        // first byte goes out (with the headers) before the stall
                        ex.getResponseBody().write(r.body, 0, 1);
                        ex.getResponseBody().flush();
                        if (r.bodyStallMillis > 0) {
                            Thread.sleep(r.bodyStallMillis);
                        }
                        ex.getResponseBody().write(r.body, 1, r.body.length - 1);
                    }
                } catch (java.io.IOException | InterruptedException ignored) {
                    // client gave up
                }
            }
            ex.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        http = new UpdateHttp(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", port), "KST4Contest/1.50.0-test", Duration.ofMillis(400));
        cache = dir.resolve("cache").resolve("kst4ContestVersionInfo.xml");
        Files.createDirectories(cache.getParent());
    }

    @AfterEach
    void stop() {
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }

    private static String feedXml(String version) {
        return "<praktiKST><latestVersion><versionNumber>1.50</versionNumber><semanticVersion>" + version
                + "</semanticVersion><adminMessage></adminMessage><majorChanges></majorChanges>"
                + "<latestVersionPathOnWebserver>x</latestVersionPathOnWebserver></latestVersion></praktiKST>";
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private void serve(String path, byte[] body) {
        replies.put(path, new Reply(200, body, 0));
    }

    private void serveSigned(String path, byte[] xml, String keyName) throws Exception {
        serve(path, xml);
        serve(path + ".sig", bytes(TestSigning.sign(xml, keyName)));
    }

    private UpdateFeedClient client(boolean withWebsite, Duration connectTimeout) throws Exception {
        URI web = withWebsite ? URI.create("http://127.0.0.1:" + port + WEB) : null;
        return new UpdateFeedClient(http, web, TestSigning.feedKey(),
                URI.create("http://127.0.0.1:" + port + FALLBACK), TestSigning.releaseKey(), cache, connectTimeout);
    }

    private UpdateFeedClient client() throws Exception {
        return client(true, Duration.ofSeconds(5));
    }

    private static String version(FeedFetchResult r) {
        return r.feed().information().getLatestSemanticVersionOnServer();
    }

    private long fileCount() throws Exception {
        try (Stream<Path> s = Files.list(cache.getParent())) {
            return s.count();
        }
    }

    private void seedCache(String ver) throws Exception {
        byte[] xml = bytes(feedXml(ver));
        Files.write(cache, xml);
        Files.writeString(Path.of(cache + ".sig"), TestSigning.sign(xml, TestSigning.FEED_KEY));
    }

    @Test
    void validFeedReplacesCache() throws Exception {
        seedCache("1.49.0");
        byte[] xml = bytes(feedXml("1.50.0"));
        serveSigned(WEB, xml, TestSigning.FEED_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.50.0", version(r));
        assertTrue(r.error().isEmpty());
        assertArrayEquals(xml, Files.readAllBytes(cache));
        assertEquals(TestSigning.sign(xml, TestSigning.FEED_KEY), Files.readString(Path.of(cache + ".sig")).trim());
        assertEquals(2, fileCount());
        assertEquals("1.50.0", version(client().readCache()));
    }

    @Test
    void htmlBodyKeepsCache() throws Exception {
        seedCache("1.49.0");
        serveSigned(WEB, bytes("<html><body>captive portal</body></html>"), TestSigning.FEED_KEY);
        serveSigned(FALLBACK, bytes("<html></html>"), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.CACHE, r.source());
        assertEquals("1.49.0", version(r));
        assertEquals(UpdateError.FEED_INVALID, r.error().orElseThrow());
        assertTrue(Files.readString(cache).contains("1.49.0"));
    }

    @Test
    void signedHollowFeedTriesFallbackAndKeepsCache() throws Exception {
        seedCache("1.49.0");
        byte[] hollow = bytes("<praktiKST><latestVersion/></praktiKST>");
        serveSigned(WEB, hollow, TestSigning.FEED_KEY);
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));

        serveSigned(FALLBACK, hollow, TestSigning.RELEASE_KEY);
        seedCache("1.49.0");
        FeedFetchResult both = client().fetch();
        assertEquals(ResultSource.CACHE, both.source());
        assertEquals("1.49.0", version(both));
        assertEquals(UpdateError.FEED_INVALID, both.error().orElseThrow());
        assertTrue(Files.readString(cache).contains("1.49.0"));
    }

    @Test
    void truncatedXmlKeepsCache() throws Exception {
        seedCache("1.49.0");
        byte[] truncated = bytes(feedXml("1.50.0").substring(0, 80));
        serveSigned(WEB, truncated, TestSigning.FEED_KEY);
        serveSigned(FALLBACK, truncated, TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.CACHE, r.source());
        assertEquals("1.49.0", version(r));
        assertEquals(UpdateError.FEED_INVALID, r.error().orElseThrow());
    }

    @Test
    void badSignatureKeepsCacheAndTriesFallback() throws Exception {
        seedCache("1.49.0");
        byte[] xml = bytes(feedXml("1.50.0"));
        serve(WEB, xml);
        serve(WEB + ".sig", bytes(TestSigning.sign(bytes("other"), TestSigning.FEED_KEY)));
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));
    }

    @Test
    void badSignatureOnBothSourcesKeepsCache() throws Exception {
        seedCache("1.49.0");
        byte[] xml = bytes(feedXml("1.50.0"));
        serve(WEB, xml);
        serve(WEB + ".sig", bytes(TestSigning.sign(bytes("other"), TestSigning.FEED_KEY)));
        serve(FALLBACK, xml);
        serve(FALLBACK + ".sig", bytes(TestSigning.sign(bytes("other"), TestSigning.RELEASE_KEY)));
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.CACHE, r.source());
        assertEquals("1.49.0", version(r));
        assertEquals(UpdateError.SIGNATURE, r.error().orElseThrow());
        assertTrue(Files.readString(cache).contains("1.49.0"));
    }

    @Test
    void missingSignatureTriesFallback() throws Exception {
        serve(WEB, bytes(feedXml("1.50.0")));
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));
    }

    @Test
    void status500TriesFallback() throws Exception {
        replies.put(WEB, new Reply(500, bytes("boom"), 0));
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));
    }

    @Test
    void status500EverywhereWithoutCacheGivesNone() throws Exception {
        replies.put(WEB, new Reply(500, bytes("boom"), 0));
        replies.put(FALLBACK, new Reply(500, bytes("boom"), 0));
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.HTTP_STATUS, r.error().orElseThrow());
        assertTrue(r.feed().isEmpty());
        assertEquals(0, fileCount());
    }

    @Test
    void oversizeFeedRejected() throws Exception {
        seedCache("1.49.0");
        byte[] big = new byte[(int) UpdateLimits.MAX_FEED_BYTES + 1];
        java.util.Arrays.fill(big, (byte) ' ');
        serveSigned(WEB, big, TestSigning.FEED_KEY);
        serveSigned(FALLBACK, big, TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.CACHE, r.source());
        assertEquals(UpdateError.TOO_LARGE, r.error().orElseThrow());
        assertEquals("1.49.0", version(r));
    }

    @Test
    void websiteFeedSignedWithReleaseKeyRejected() throws Exception {
        serveSigned(WEB, bytes(feedXml("1.50.0")), TestSigning.RELEASE_KEY);
        serveSigned(FALLBACK, bytes(feedXml("1.50.0")), TestSigning.FEED_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.SIGNATURE, r.error().orElseThrow());
    }

    @Test
    void fallbackFeedSignedWithFeedKeyRejected() throws Exception {
        serveSigned(FALLBACK, bytes(feedXml("1.50.0")), TestSigning.FEED_KEY);
        FeedFetchResult r = client(false, Duration.ofSeconds(5)).fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.SIGNATURE, r.error().orElseThrow());
    }

    @Test
    void fallbackFeedSignedWithReleaseKeyAccepted() throws Exception {
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client().fetch();
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));
    }

    @Test
    void noFeedUrlUsesFallbackOnly() throws Exception {
        serveSigned(WEB, bytes(feedXml("1.50.0")), TestSigning.FEED_KEY);
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        FeedFetchResult r = client(false, Duration.ofSeconds(5)).fetch();
        assertEquals("1.51.0", version(r));
    }

    @Test
    void missingKeyDisablesThatSource() throws Exception {
        serveSigned(WEB, bytes(feedXml("1.50.0")), TestSigning.FEED_KEY);
        UpdateFeedClient noKeys = new UpdateFeedClient(http, URI.create("http://127.0.0.1:" + port + WEB), null,
                URI.create("http://127.0.0.1:" + port + FALLBACK), null, cache, Duration.ofSeconds(5));
        FeedFetchResult r = noKeys.fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.NOT_CONFIGURED, r.error().orElseThrow(),
                "a build without keys is not a bad signature");
        assertEquals(0, requests.get(), "a source without its key is never asked");
        assertEquals(0, fileCount());
    }

    @Test
    void aRealAttemptsErrorBeatsAMissingKey() throws Exception {
        UpdateFeedClient websiteWithoutKey = new UpdateFeedClient(http, URI.create("http://127.0.0.1:" + port + WEB),
                null, URI.create("http://127.0.0.1:" + port + FALLBACK), TestSigning.releaseKey(), cache,
                Duration.ofSeconds(5));
        FeedFetchResult r = websiteWithoutKey.fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.HTTP_STATUS, r.error().orElseThrow());
        assertEquals(1, requests.get(), "only the fallback, which has its key, was asked");
    }

    @Test
    void timeoutIsFailureWithoutException() throws Exception {
        replies.put(WEB, new Reply(200, bytes(feedXml("1.50.0")), 3000));
        replies.put(FALLBACK, new Reply(200, bytes(feedXml("1.50.0")), 3000));
        FeedFetchResult r = client(true, Duration.ofMillis(300)).fetch();
        assertEquals(ResultSource.NONE, r.source());
        assertEquals(UpdateError.TIMEOUT, r.error().orElseThrow());
    }

    @Test
    void bodyStallOnWebsiteFallsThroughToFallback() throws Exception {
        replies.put(WEB, new Reply(200, bytes(feedXml("1.50.0")), 0, 5000));
        serveSigned(FALLBACK, bytes(feedXml("1.51.0")), TestSigning.RELEASE_KEY);
        long start = System.nanoTime();
        FeedFetchResult r = client().fetch();
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3000);
        assertEquals(ResultSource.NETWORK, r.source());
        assertEquals("1.51.0", version(r));
    }

    @Test
    void bodyStallEverywhereFallsBackToCache() throws Exception {
        seedCache("1.49.0");
        replies.put(WEB, new Reply(200, bytes(feedXml("1.50.0")), 0, 5000));
        replies.put(FALLBACK, new Reply(200, bytes(feedXml("1.50.0")), 0, 5000));
        long start = System.nanoTime();
        FeedFetchResult r = client().fetch();
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 4000);
        assertEquals(ResultSource.CACHE, r.source());
        assertEquals(UpdateError.TIMEOUT, r.error().orElseThrow());
        assertEquals("1.49.0", version(r));
    }

    @Test
    void cacheReadVerifiesSignature() throws Exception {
        seedCache("1.49.0");
        FeedFetchResult ok = client().readCache();
        assertEquals(ResultSource.CACHE, ok.source());
        assertEquals("1.49.0", version(ok));
        assertTrue(ok.cacheTime() != null);

        Files.writeString(cache, feedXml("9.9.9"));
        FeedFetchResult tampered = client().readCache();
        assertEquals(ResultSource.NONE, tampered.source());
        assertEquals(UpdateError.SIGNATURE, tampered.error().orElseThrow());
    }

    @Test
    void cacheSignedWithReleaseKeyIsAccepted() throws Exception {
        byte[] xml = bytes(feedXml("1.49.0"));
        Files.write(cache, xml);
        Files.writeString(Path.of(cache + ".sig"), TestSigning.sign(xml, TestSigning.RELEASE_KEY));
        assertEquals(ResultSource.CACHE, client().readCache().source());
    }

    @Test
    void unsignedCacheOfAnOlderClientReadsAsNone() throws Exception {
        // Clients before #61 wrote the feed to the same file without a signature.
        Files.writeString(cache, feedXml("9.9.9"));
        FeedFetchResult r = client().readCache();
        assertEquals(ResultSource.NONE, r.source());
        assertTrue(r.error().isEmpty());
    }

    @Test
    void staleSignatureNextToAnOlderClientsFeedReadsAsNone() throws Exception {
        // A downgrade overwrote the signed feed; the old .sig no longer matches.
        seedCache("1.49.0");
        Files.writeString(cache, feedXml("1.44.0"));
        assertEquals(ResultSource.NONE, client().readCache().source());
    }

    @Test
    void missingCacheGivesNoneWithoutError() throws Exception {
        FeedFetchResult r = client().readCache();
        assertEquals(ResultSource.NONE, r.source());
        assertTrue(r.error().isEmpty());
    }

    @Test
    void tempFilesRemovedOnFailure() throws Exception {
        seedCache("1.49.0");
        serve(WEB, bytes("<html></html>"));
        replies.put(FALLBACK, new Reply(500, bytes("x"), 0));
        client().fetch();
        assertEquals(2, fileCount());
        try (Stream<Path> s = Files.list(cache.getParent())) {
            assertTrue(s.allMatch(p -> p.getFileName().toString().startsWith("kst4ContestVersionInfo.xml")));
        }
    }
}
