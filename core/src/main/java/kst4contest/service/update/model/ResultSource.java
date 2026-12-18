package kst4contest.service.update.model;

/** Where the data of an update feed result came from. */
public enum ResultSource {
    /** Freshly fetched and verified in this call. */
    NETWORK,
    /** Read from the verified local cache. */
    CACHE,
    /** Neither the network nor the cache delivered a usable feed. */
    NONE
}
