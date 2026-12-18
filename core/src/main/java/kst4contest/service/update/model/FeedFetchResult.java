package kst4contest.service.update.model;

import java.time.Instant;
import java.util.Optional;

/** Outcome of a feed fetch or cache read: the parsed feed (if any), its origin and the last failure. */
public class FeedFetchResult {

    private final ResultSource source;
    private final ParsedUpdateFeed feed;
    private final UpdateError error;
    private final Instant cacheTime;

    public FeedFetchResult(ResultSource source, ParsedUpdateFeed feed, UpdateError error, Instant cacheTime) {
        this.source = source;
        this.feed = feed;
        this.error = error;
        this.cacheTime = cacheTime;
    }

    /** Result without a usable feed. */
    public static FeedFetchResult none(UpdateError error) {
        return new FeedFetchResult(ResultSource.NONE, ParsedUpdateFeed.empty(), error, null);
    }

    public ResultSource source() {
        return source;
    }

    /** The verified feed; {@link ParsedUpdateFeed#empty()} when {@link #source()} is {@code NONE}. */
    public ParsedUpdateFeed feed() {
        return feed;
    }

    /**
     * Why the network path failed (set for {@code CACHE} after a failed fetch and for {@code NONE});
     * empty when the data is fresh or no cache existed and nothing failed.
     */
    public Optional<UpdateError> error() {
        return Optional.ofNullable(error);
    }

    /**
     * When the feed data was stored: the time of the fetch for {@code NETWORK}, the modification time of the
     * cache file for {@code CACHE}, {@code null} for {@code NONE}.
     */
    public Instant cacheTime() {
        return cacheTime;
    }
}
