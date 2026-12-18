package kst4contest.service.update.model;

/** Outcome category of an update check; the UI maps each value to a translated message. */
public enum UpdateCheckState {
    /** A check is running (published for manual checks only). */
    CHECKING,
    /** The installed build is current. */
    UP_TO_DATE,
    /** A newer release exists and a package for this installation can be downloaded. */
    UPDATE_AVAILABLE,
    /** A newer release exists but can only be pointed out (no package, or not downloadable here). */
    HINT_ONLY,
    /** No usable feed: the network failed and no recent verified cache exists. */
    FAILED
}
