package kst4contest.service.update.model;

/** Installation type of the running application, as stamped at build time. */
public enum PackageType {
    WINDOWS_ZIP("windows-zip", UpdateStrategy.MSI_MANUAL, true, ".msi"),
    WINDOWS_MSI("windows-msi", UpdateStrategy.MSI_INSTALL, true, ".msi"),
    MACOS_DMG("macos-dmg", UpdateStrategy.DMG_OPEN, true, ".dmg"),
    LINUX_APPIMAGE("linux-appimage", UpdateStrategy.APPIMAGE_REPLACE, true, ".AppImage"),
    FLATPAK("flatpak", UpdateStrategy.FLATPAK_HINT, false, null),
    LINUX_DEB("linux-deb", UpdateStrategy.PACKAGE_MANAGER_HINT, false, null),
    LINUX_RPM("linux-rpm", UpdateStrategy.PACKAGE_MANAGER_HINT, false, null),
    LINUX_ARCH("linux-arch", UpdateStrategy.PACKAGE_MANAGER_HINT, false, null),
    UNKNOWN("unknown", UpdateStrategy.RELEASE_PAGE, false, null);

    private final String feedId;
    private final UpdateStrategy strategy;
    private final boolean allowsDownload;
    private final String fileExtension;

    PackageType(String feedId, UpdateStrategy strategy, boolean allowsDownload, String fileExtension) {
        this.feedId = feedId;
        this.strategy = strategy;
        this.allowsDownload = allowsDownload;
        this.fileExtension = fileExtension;
    }

    /** Identifier used in the build property and in the version feed. */
    public String feedId() {
        return feedId;
    }

    /** Maps a feed identifier to its type; {@code null} or an unrecognised value gives {@link #UNKNOWN}. */
    public static PackageType fromFeedId(String feedId) {
        for (PackageType type : values()) {
            if (type.feedId.equals(feedId)) {
                return type;
            }
        }
        return UNKNOWN;
    }

    public UpdateStrategy updateStrategy() {
        return strategy;
    }

    /** Whether the application may download an installer for this type. */
    public boolean allowsDownload() {
        return allowsDownload;
    }

    /** Extension of the downloadable asset, or {@code null} when nothing is downloaded. */
    public String fileExtension() {
        return fileExtension;
    }

    /** The package whose feed entry applies; a ZIP installation is updated through the MSI. */
    public PackageType feedPackage() {
        return this == WINDOWS_ZIP ? WINDOWS_MSI : this;
    }
}
