package kst4contest.service.update.model;

import kst4contest.model.UpdateInformation;

import java.util.List;

/** Result of parsing the version feed: the legacy information plus the validated package entries. */
public class ParsedUpdateFeed {

    private final UpdateInformation information;
    private final List<UpdatePackageInfo> packages;
    private final boolean empty;

    public ParsedUpdateFeed(UpdateInformation information, List<UpdatePackageInfo> packages) {
        this(information, packages, false);
    }

    private ParsedUpdateFeed(UpdateInformation information, List<UpdatePackageInfo> packages, boolean empty) {
        this.information = information;
        this.packages = List.copyOf(packages);
        this.empty = empty;
    }

    /** Result for a feed that could not be parsed at all. */
    public static ParsedUpdateFeed empty() {
        return new ParsedUpdateFeed(new UpdateInformation(), List.of(), true);
    }

    public UpdateInformation information() {
        return information;
    }

    /** Validated package entries; empty when the block is missing or was rejected. */
    public List<UpdatePackageInfo> packages() {
        return packages;
    }

    /** {@code true} when the feed was unreadable or carried no {@code <latestVersion>} with a usable version. */
    public boolean isEmpty() {
        return empty;
    }
}
