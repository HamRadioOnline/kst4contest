package kst4contest.service.update;

import kst4contest.service.update.model.FeedFetchResult;

/** Supplies the verified update feed; lets the check service be tested without HTTP. */
public interface FeedSource {

    /** Fetches a fresh feed from the network, falling back to the verified cache; never throws. */
    FeedFetchResult fetch();

    /** Reads only the local cache, re-verifying its signature; never throws. */
    FeedFetchResult readCache();
}
