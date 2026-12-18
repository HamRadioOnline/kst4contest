package kst4contest.service.update.model;

/** How an available update is delivered to the user for a given installation type. */
public enum UpdateStrategy {
    /** Download the MSI and hand it to the Windows installer. */
    MSI_INSTALL,
    /** Download the MSI but let the user run it manually (ZIP installation). */
    MSI_MANUAL,
    /** Download the DMG and open it. */
    DMG_OPEN,
    /** Download the new AppImage and replace the running one. */
    APPIMAGE_REPLACE,
    /** Show a hint to update through Flatpak. */
    FLATPAK_HINT,
    /** Show a hint to update through the system package manager. */
    PACKAGE_MANAGER_HINT,
    /** Only point to the release page. */
    RELEASE_PAGE
}
