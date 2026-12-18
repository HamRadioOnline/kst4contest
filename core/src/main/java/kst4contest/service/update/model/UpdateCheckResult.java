package kst4contest.service.update.model;

import kst4contest.model.UpdateInformation;

import java.util.Optional;

/** Immutable result of one update check, handed to the UI through an observable value. */
public class UpdateCheckResult {

    private final UpdateCheckState state;
    private final ResultSource source;
    private final UpdateInformation information;
    private final UpdatePackageInfo selectedPackage;
    private final PackageType installedType;
    private final String latestVersion;
    private final UpdateError error;
    private final boolean fromManualCheck;

    /**
     * @param selectedPackage the package to download, or {@code null}; only ever a package that matches the
     *                        installed type and architecture and passed the package policy
     * @param error           why the network path failed, or {@code null}
     */
    public UpdateCheckResult(UpdateCheckState state, ResultSource source, UpdateInformation information,
                             UpdatePackageInfo selectedPackage, PackageType installedType, String latestVersion,
                             UpdateError error, boolean fromManualCheck) {
        this.state = state;
        this.source = source;
        this.information = information;
        this.selectedPackage = selectedPackage;
        this.installedType = installedType;
        this.latestVersion = latestVersion == null ? "" : latestVersion;
        this.error = error;
        this.fromManualCheck = fromManualCheck;
    }

    public UpdateCheckState state() {
        return state;
    }

    public ResultSource source() {
        return source;
    }

    /** The legacy feed content (change log, messages); empty information when no feed was available. */
    public UpdateInformation information() {
        return information;
    }

    public Optional<UpdatePackageInfo> selectedPackage() {
        return Optional.ofNullable(selectedPackage);
    }

    public PackageType installedType() {
        return installedType;
    }

    /** The version the feed announces, for display; empty when unknown. */
    public String latestVersion() {
        return latestVersion;
    }

    public Optional<UpdateError> error() {
        return Optional.ofNullable(error);
    }

    public boolean fromManualCheck() {
        return fromManualCheck;
    }
}
