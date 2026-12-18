package kst4contest.service.update.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackageTypeTest {

    @ParameterizedTest
    @EnumSource(PackageType.class)
    void feedIdRoundTrips(PackageType type) {
        assertEquals(type, PackageType.fromFeedId(type.feedId()));
    }

    @Test
    void unknownOrNullFeedIdIsUnknown() {
        assertEquals(PackageType.UNKNOWN, PackageType.fromFeedId(null));
        assertEquals(PackageType.UNKNOWN, PackageType.fromFeedId("solaris-pkg"));
        assertEquals(PackageType.WINDOWS_ZIP, PackageType.fromFeedId("windows-zip"));
    }

    @ParameterizedTest
    @EnumSource(value = PackageType.class,
            names = {"FLATPAK", "UNKNOWN", "LINUX_DEB", "LINUX_RPM", "LINUX_ARCH"})
    void noDownloadForHintOnlyTypes(PackageType type) {
        assertFalse(type.allowsDownload());
    }

    @ParameterizedTest
    @EnumSource(value = PackageType.class,
            names = {"WINDOWS_ZIP", "WINDOWS_MSI", "MACOS_DMG", "LINUX_APPIMAGE"})
    void downloadForInstallableTypes(PackageType type) {
        assertTrue(type.allowsDownload());
    }

    @Test
    void strategyMapping() {
        assertEquals(UpdateStrategy.MSI_INSTALL, PackageType.WINDOWS_MSI.updateStrategy());
        assertEquals(UpdateStrategy.MSI_MANUAL, PackageType.WINDOWS_ZIP.updateStrategy());
        assertEquals(UpdateStrategy.DMG_OPEN, PackageType.MACOS_DMG.updateStrategy());
        assertEquals(UpdateStrategy.APPIMAGE_REPLACE, PackageType.LINUX_APPIMAGE.updateStrategy());
        assertEquals(UpdateStrategy.FLATPAK_HINT, PackageType.FLATPAK.updateStrategy());
        assertEquals(UpdateStrategy.PACKAGE_MANAGER_HINT, PackageType.LINUX_DEB.updateStrategy());
        assertEquals(UpdateStrategy.PACKAGE_MANAGER_HINT, PackageType.LINUX_RPM.updateStrategy());
        assertEquals(UpdateStrategy.PACKAGE_MANAGER_HINT, PackageType.LINUX_ARCH.updateStrategy());
        assertEquals(UpdateStrategy.RELEASE_PAGE, PackageType.UNKNOWN.updateStrategy());
    }

    @Test
    void fileExtensionAndFeedPackage() {
        assertEquals(".msi", PackageType.WINDOWS_ZIP.fileExtension());
        assertEquals(".msi", PackageType.WINDOWS_MSI.fileExtension());
        assertEquals(".dmg", PackageType.MACOS_DMG.fileExtension());
        assertEquals(".AppImage", PackageType.LINUX_APPIMAGE.fileExtension());
        assertNull(PackageType.FLATPAK.fileExtension());
        assertNull(PackageType.UNKNOWN.fileExtension());
        assertEquals(PackageType.WINDOWS_MSI, PackageType.WINDOWS_ZIP.feedPackage());
        assertEquals(PackageType.MACOS_DMG, PackageType.MACOS_DMG.feedPackage());
    }
}
