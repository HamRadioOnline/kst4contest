package kst4contest.service.update.model;

/** Failure categories of the in-app update; the UI maps each value to a translated message. */
public enum UpdateError {
    NETWORK,
    HTTP_STATUS,
    TOO_LARGE,
    STALLED,
    TIMEOUT,
    POLICY,
    SIGNATURE,
    CHECKSUM_MISSING,
    CHECKSUM_MISMATCH,
    FEED_INVALID,
    DISK_SPACE,
    BUSY,
    CANCELLED,
    AUTHENTICODE,
    IO,
    /** The build carries no public key for the source, so it was not asked at all. */
    NOT_CONFIGURED
}
