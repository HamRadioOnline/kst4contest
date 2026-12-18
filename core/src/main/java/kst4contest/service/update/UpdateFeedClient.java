package kst4contest.service.update;

import kst4contest.service.update.model.FeedFetchResult;
import kst4contest.service.update.model.ParsedUpdateFeed;
import kst4contest.service.update.model.ResultSource;
import kst4contest.service.update.model.UpdateError;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Fetches the signed update feed and keeps a verified cache. The website feed must verify with the feed
 * key, the GitHub fallback feed with the release key; a source without its key never succeeds. Only a feed
 * that is within limits, correctly signed and parseable replaces the cache.
 */
public final class UpdateFeedClient implements FeedSource {

    private static final Logger LOG = Logger.getLogger(UpdateFeedClient.class.getName());

    private final UpdateHttp http;
    private final URI websiteUrl;
    private final PublicKey feedKey;
    private final URI fallbackUrl;
    private final PublicKey releaseKey;
    private final Path cacheFile;
    private final Duration connectTimeout;

    /** @param cacheFile the cached feed; its signature lives next to it as {@code <cacheFile>.sig} */
    public UpdateFeedClient(UpdateHttp http, BuildInfo info, Path cacheFile) {
        this(http, info.feedUrl().orElse(null), info.feedKey().orElse(null), info.fallbackFeedUrl(),
                info.releaseKey().orElse(null), cacheFile, UpdateLimits.CONNECT_TIMEOUT);
    }

    /** Explicit sources; {@code websiteUrl} and the keys may be {@code null}. Visible for tests. */
    UpdateFeedClient(UpdateHttp http, URI websiteUrl, PublicKey feedKey, URI fallbackUrl, PublicKey releaseKey,
                     Path cacheFile, Duration connectTimeout) {
        this.http = http;
        this.websiteUrl = websiteUrl;
        this.feedKey = feedKey;
        this.fallbackUrl = fallbackUrl;
        this.releaseKey = releaseKey;
        this.cacheFile = cacheFile;
        this.connectTimeout = connectTimeout;
    }

    /**
     * Tries the website, then the GitHub fallback, then the cache. The reported error is the last real
     * attempt's; {@link UpdateError#NOT_CONFIGURED} only when every source was skipped for a missing key.
     */
    @Override
    public FeedFetchResult fetch() {
        UpdateError attemptError = null;
        boolean skipped = false;
        try {
            if (websiteUrl != null) {
                Fetched web = tryFetch(websiteUrl, feedKey);
                if (web.feed != null) {
                    return store(web);
                }
                if (web.error == UpdateError.NOT_CONFIGURED) {
                    skipped = true;
                } else {
                    attemptError = web.error;
                }
            }
            Fetched fallback = tryFetch(fallbackUrl, releaseKey);
            if (fallback.feed != null) {
                return store(fallback);
            }
            if (fallback.error == UpdateError.NOT_CONFIGURED) {
                skipped = true;
            } else {
                attemptError = fallback.error;
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Unexpected failure while fetching the update feed", e);
            attemptError = UpdateError.IO;
        }
        UpdateError lastError = attemptError != null ? attemptError
                : skipped ? UpdateError.NOT_CONFIGURED : UpdateError.NETWORK;
        FeedFetchResult cached = readCache();
        if (cached.source() == ResultSource.CACHE) {
            return new FeedFetchResult(ResultSource.CACHE, cached.feed(), lastError, cached.cacheTime());
        }
        return FeedFetchResult.none(lastError);
    }

    @Override
    public FeedFetchResult readCache() {
        try {
            Path sigFile = signatureFile();
            if (!Files.isRegularFile(cacheFile) || !Files.isRegularFile(sigFile)) {
                return FeedFetchResult.none(null);
            }
            byte[] xml = readFileLimited(cacheFile, UpdateLimits.MAX_FEED_BYTES);
            String signature = new String(readFileLimited(sigFile, UpdateLimits.MAX_SIGNATURE_BYTES),
                    StandardCharsets.UTF_8);
            if (!verifiesWithEither(xml, signature)) {
                return FeedFetchResult.none(UpdateError.SIGNATURE);
            }
            ParsedUpdateFeed feed = UpdateFeedParser.parse(xml);
            if (feed.isEmpty()) {
                return FeedFetchResult.none(UpdateError.FEED_INVALID);
            }
            return new FeedFetchResult(ResultSource.CACHE, feed, null,
                    Files.getLastModifiedTime(cacheFile).toInstant());
        } catch (UpdateHttpException e) {
            return FeedFetchResult.none(e.error());
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.FINE, "Update cache unreadable", e);
            return FeedFetchResult.none(UpdateError.IO);
        }
    }

    private boolean verifiesWithEither(byte[] xml, String signature) {
        return (feedKey != null && UpdateSignatureVerifier.verify(feedKey, xml, signature))
                || (releaseKey != null && UpdateSignatureVerifier.verify(releaseKey, xml, signature));
    }

    /** Result of one source: either a verified feed with its raw bytes or the reason it failed. */
    private static final class Fetched {
        final ParsedUpdateFeed feed;
        final byte[] xml;
        final byte[] signature;
        final UpdateError error;

        Fetched(ParsedUpdateFeed feed, byte[] xml, byte[] signature, UpdateError error) {
            this.feed = feed;
            this.xml = xml;
            this.signature = signature;
            this.error = error;
        }

        static Fetched failure(UpdateError error) {
            return new Fetched(null, null, null, error);
        }
    }

    private Fetched tryFetch(URI feedUrl, PublicKey key) {
        if (key == null) {
            // No key in this build: asking the source could never succeed, so it is not asked.
            return Fetched.failure(UpdateError.NOT_CONFIGURED);
        }
        try {
            byte[] xml = download(feedUrl, UpdateLimits.MAX_FEED_BYTES);
            byte[] signature = download(URI.create(feedUrl + ".sig"), UpdateLimits.MAX_SIGNATURE_BYTES);
            if (!UpdateSignatureVerifier.verify(key, xml, new String(signature, StandardCharsets.UTF_8))) {
                return Fetched.failure(UpdateError.SIGNATURE);
            }
            ParsedUpdateFeed feed = UpdateFeedParser.parse(xml);
            if (feed.isEmpty()) {
                return Fetched.failure(UpdateError.FEED_INVALID);
            }
            return new Fetched(feed, xml, signature, null);
        } catch (UpdateHttpException e) {
            return Fetched.failure(e.error());
        } catch (IOException e) {
            return Fetched.failure(UpdateError.NETWORK);
        }
    }

    private byte[] download(URI uri, long maxBytes) throws IOException {
        HttpResponse<InputStream> response = http.get(uri, connectTimeout);
        try (InputStream in = response.body()) {
            return http.readBody(in, maxBytes);
        }
    }

    private FeedFetchResult store(Fetched fetched) {
        Instant now = Instant.now();
        try {
            writeCache(fetched.xml, fetched.signature);
        } catch (IOException e) {
            // the fresh feed is still good; only the offline copy is lost
            LOG.log(Level.WARNING, "Could not update the feed cache", e);
        }
        return new FeedFetchResult(ResultSource.NETWORK, fetched.feed, null, now);
    }

    private void writeCache(byte[] xml, byte[] signature) throws IOException {
        Path dir = cacheFile.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmpFeed = null;
        Path tmpSig = null;
        try {
            tmpFeed = Files.createTempFile(dir, "feed-", ".tmp");
            tmpSig = Files.createTempFile(dir, "feed-", ".sig.tmp");
            Files.write(tmpFeed, xml);
            Files.write(tmpSig, signature);
            move(tmpFeed, cacheFile);
            tmpFeed = null;
            move(tmpSig, signatureFile());
            tmpSig = null;
        } finally {
            deleteQuietly(tmpFeed);
            deleteQuietly(tmpSig);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // nothing more to do for a temp file
            }
        }
    }

    private Path signatureFile() {
        return cacheFile.resolveSibling(cacheFile.getFileName() + ".sig");
    }

    private static byte[] readFileLimited(Path file, long maxBytes) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return UpdateHttp.readLimited(in, maxBytes);
        }
    }
}
