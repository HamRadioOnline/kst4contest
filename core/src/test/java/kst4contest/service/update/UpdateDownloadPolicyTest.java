package kst4contest.service.update;

import kst4contest.service.update.UpdateDownloadPolicy.PolicyViolation;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.UpdatePackageInfo;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateDownloadPolicyTest {

    private static final String REPO = "HamRadioOnline/kst4contest";
    private static final String VERSION = "1.50.0";
    private static final String FILE = "KST4Contest-v1.50.0-windows-x64.msi";
    private static final String GOOD = "https://github.com/" + REPO + "/releases/download/v" + VERSION + "/" + FILE;

    private final UpdateDownloadPolicy policy = UpdateDownloadPolicy.production(REPO);

    private Optional<PolicyViolation> url(String uri) {
        return policy.checkDownloadUrl(URI.create(uri), VERSION, FILE);
    }

    @Test
    void acceptsTheCanonicalUrl() {
        assertEquals(Optional.empty(), url(GOOD));
        assertEquals(Optional.empty(), url(GOOD.replace("github.com", "github.com:443")));
        assertEquals(Optional.empty(), url(GOOD.replace("github.com", "GitHub.com")));
    }

    @Test
    void rejectsStructuralViolations() {
        assertEquals(Optional.of(PolicyViolation.SCHEME), url(GOOD.replace("https", "http")));
        assertEquals(Optional.of(PolicyViolation.USER_INFO), url(GOOD.replace("//github.com", "//user@github.com")));
        assertEquals(Optional.of(PolicyViolation.USER_INFO),
                url(GOOD.replace("//github.com", "//github.com@evil.com")));
        assertEquals(Optional.of(PolicyViolation.PORT), url(GOOD.replace("github.com", "github.com:8443")));
        assertEquals(Optional.of(PolicyViolation.HOST), url(GOOD.replace("github.com", "evil.com")));
        assertEquals(Optional.of(PolicyViolation.HOST), url(GOOD.replace("github.com", "github.com.evil.com")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD + "?x=1"));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD + "#frag"));
    }

    @Test
    void rejectsTraversalAndEncodedSeparators() {
        assertEquals(Optional.of(PolicyViolation.PATH),
                url("https://github.com/" + REPO + "/releases/download/v" + VERSION + "/../" + FILE));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/releases", "/%2e%2e/releases")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/releases", "/%2E./releases")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/download", "%2fdownload")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/download", "%2Fdownload")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/download", "%5cdownload")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/download", "%5Cdownload")));
    }

    @Test
    void rejectsOtherRepositoryTagOrFile() {
        assertEquals(Optional.of(PolicyViolation.REPOSITORY), url(GOOD.replace(REPO, "evil/kst4contest")));
        assertEquals(Optional.of(PolicyViolation.TAG), url(GOOD.replace("/v1.50.0/", "/v1.49.0/")));
        assertEquals(Optional.of(PolicyViolation.TAG), url(GOOD.replace("/v1.50.0/", "/1.50.0/")));
        assertEquals(Optional.of(PolicyViolation.FILE_NAME), url(GOOD.replace(FILE, "other.msi")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD.replace("/download/", "/archive/")));
        assertEquals(Optional.of(PolicyViolation.PATH), url(GOOD + "/extra"));
    }

    @Test
    void fileNameRules() {
        assertTrue(UpdateDownloadPolicy.isValidFileName(FILE, PackageType.WINDOWS_MSI));
        assertTrue(UpdateDownloadPolicy.isValidFileName("KST4Contest-v1.50.0-linux-x86_64.AppImage",
                PackageType.LINUX_APPIMAGE));
        assertTrue(UpdateDownloadPolicy.isValidFileName("KST4Contest-v1.50.0-macos-arm64.dmg", PackageType.MACOS_DMG));
        assertFalse(UpdateDownloadPolicy.isValidFileName("C:evil.msi", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName("..\\x.msi", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName("a/b.msi", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName(".hidden.msi", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName("CON", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName("KST4Contest-v1.50.0-windows-x64.zip", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName("x".repeat(121) + ".msi", PackageType.WINDOWS_MSI));
        assertFalse(UpdateDownloadPolicy.isValidFileName(null, PackageType.WINDOWS_MSI));
        // A type without extension only gets the structural check.
        assertTrue(UpdateDownloadPolicy.isValidFileName("SHA256SUMS.txt", PackageType.UNKNOWN));
    }

    @Test
    void windowsDeviceNamesAreRejectedWithAnyExtensionAndCase() {
        for (String device : List.of("CON", "PRN", "AUX", "NUL", "COM1", "COM9", "LPT1", "LPT9")) {
            for (String name : List.of(device + ".msi", device.toLowerCase() + ".msi", device + ".tar.msi",
                    device.charAt(0) + device.substring(1).toLowerCase() + ".msi")) {
                assertFalse(UpdateLimits.FILE_NAME.matcher(name).matches(), name);
                assertFalse(UpdateDownloadPolicy.isValidFileName(name, PackageType.WINDOWS_MSI), name);
            }
            assertFalse(UpdateLimits.FILE_NAME.matcher(device).matches(), device);
        }
        // Only the exact device stem is a device; longer names are ordinary files.
        for (String name : List.of("CONSOLE.msi", "COM10.msi", "LPT0.msi", "COM0.msi", "NULL.msi", "AUXILIARY.msi",
                "KST4Contest-CON.msi")) {
            assertTrue(UpdateDownloadPolicy.isValidFileName(name, PackageType.WINDOWS_MSI), name);
        }
    }

    private static UpdatePackageInfo pkg(PackageType type, String name, long size) {
        return new UpdatePackageInfo(type, "x86_64", name, size);
    }

    @Test
    void packageChecks() {
        assertEquals(Optional.empty(),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, 1000), PackageType.WINDOWS_ZIP));
        assertEquals(Optional.empty(),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, (1L << 30) - 1), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.SIZE),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, 0), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.SIZE),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, -5), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.SIZE),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, 1L << 30), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.FILE_NAME),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, "C:evil.msi", 10), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.EXTENSION), policy.checkPackage(
                pkg(PackageType.WINDOWS_MSI, "KST4Contest-v1.50.0-windows-x64.zip", 10), PackageType.WINDOWS_MSI));
        // A device name is no file name at all (H3), whatever its extension.
        assertEquals(Optional.of(PolicyViolation.FILE_NAME),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, "CON", 10), PackageType.WINDOWS_MSI));
    }

    @Test
    void offeredPackageMustMatchTheInstalledPlatform() {
        assertEquals(Optional.of(PolicyViolation.PACKAGE_TYPE),
                policy.checkPackage(pkg(PackageType.LINUX_DEB, "evil.exe", 10), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.PACKAGE_TYPE),
                policy.checkPackage(pkg(PackageType.UNKNOWN, "evil.exe", 10), PackageType.WINDOWS_MSI));
        assertEquals(Optional.of(PolicyViolation.PACKAGE_TYPE),
                policy.checkPackage(pkg(PackageType.MACOS_DMG, "a.dmg", 10), PackageType.WINDOWS_MSI));
        assertEquals(Optional.empty(),
                policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, 10), PackageType.WINDOWS_ZIP));
    }

    @Test
    void packageTypesWithoutDownloadAreRejected() {
        for (PackageType installed : new PackageType[]{PackageType.FLATPAK, PackageType.UNKNOWN,
                PackageType.LINUX_DEB, PackageType.LINUX_RPM, PackageType.LINUX_ARCH}) {
            assertEquals(Optional.of(PolicyViolation.PACKAGE_TYPE),
                    policy.checkPackage(pkg(PackageType.WINDOWS_MSI, FILE, 10), installed), installed.name());
        }
    }

    private Optional<PolicyViolation> redirect(String from, String to) {
        return policy.checkRedirect(URI.create(from), URI.create(to));
    }

    @Test
    void redirectRules() {
        assertEquals(Optional.empty(),
                redirect(GOOD, "https://release-assets.githubusercontent.com/github-production-release-asset/1/2?sig=abc"));
        assertEquals(Optional.empty(), redirect("https://github.com/" + REPO + "/releases/latest/download/a.xml", GOOD));
        assertEquals(Optional.empty(), redirect(GOOD, "https://github.com/" + REPO + "/releases/download/v1/x"));
        assertEquals(Optional.of(PolicyViolation.REPOSITORY),
                redirect(GOOD, "https://github.com/other/repo/releases/download/v1/x"));
        assertEquals(Optional.of(PolicyViolation.REPOSITORY),
                redirect(GOOD, "https://github.com/" + REPO + "/issues/1"));
        assertEquals(Optional.of(PolicyViolation.HOST),
                redirect(GOOD, "https://objects.githubusercontent.com/x"));
        assertEquals(Optional.of(PolicyViolation.SCHEME),
                redirect(GOOD, "http://release-assets.githubusercontent.com/x"));
        assertEquals(Optional.of(PolicyViolation.SCHEME), redirect(GOOD, "http://github.com/" + REPO + "/releases/x"));
        assertEquals(Optional.of(PolicyViolation.USER_INFO),
                redirect(GOOD, "https://u@release-assets.githubusercontent.com/x"));
        assertEquals(Optional.of(PolicyViolation.PORT),
                redirect(GOOD, "https://release-assets.githubusercontent.com:8443/x"));
        assertEquals(Optional.of(PolicyViolation.PATH),
                redirect(GOOD, "https://github.com/" + REPO + "/releases/%2e%2e/x"));
    }

    @Test
    void releaseAssetUrls() {
        String base = "https://github.com/" + REPO + "/releases/";
        assertEquals(Optional.empty(),
                policy.checkReleaseAssetUrl(URI.create(base + "download/v1.50.0/SHA256SUMS.txt")));
        assertEquals(Optional.empty(),
                policy.checkReleaseAssetUrl(URI.create(base + "download/v1.50.0/SHA256SUMS.txt.sig")));
        assertEquals(Optional.empty(),
                policy.checkReleaseAssetUrl(URI.create(base + "latest/download/kst4ContestVersionInfo.xml")));
        assertEquals(Optional.of(PolicyViolation.SCHEME),
                policy.checkReleaseAssetUrl(URI.create(base.replace("https", "http") + "latest/download/a.xml")));
        assertEquals(Optional.of(PolicyViolation.HOST),
                policy.checkReleaseAssetUrl(URI.create("https://evil.com/" + REPO + "/releases/latest/download/a.xml")));
        assertEquals(Optional.of(PolicyViolation.USER_INFO),
                policy.checkReleaseAssetUrl(URI.create(base.replace("//", "//u@") + "latest/download/a.xml")));
        assertEquals(Optional.of(PolicyViolation.PORT),
                policy.checkReleaseAssetUrl(URI.create(base.replace("github.com", "github.com:81") + "latest/download/a.xml")));
        assertEquals(Optional.of(PolicyViolation.REPOSITORY), policy.checkReleaseAssetUrl(
                URI.create("https://github.com/other/repo/releases/latest/download/a.xml")));
        assertEquals(Optional.of(PolicyViolation.PATH),
                policy.checkReleaseAssetUrl(URI.create(base + "download/v1.50.0/../x")));
        assertEquals(Optional.of(PolicyViolation.PATH),
                policy.checkReleaseAssetUrl(URI.create(base + "download/v1.50.0/%2e%2e")));
        assertEquals(Optional.of(PolicyViolation.PATH),
                policy.checkReleaseAssetUrl(URI.create(base + "download/v1.50.0/a%2fb")));
        assertEquals(Optional.of(PolicyViolation.PATH),
                policy.checkReleaseAssetUrl(URI.create(base + "tag/v1.50.0")));
        assertEquals(Optional.of(PolicyViolation.FILE_NAME),
                policy.checkReleaseAssetUrl(URI.create(base + "latest/download/.hidden")));
        assertEquals(Optional.of(PolicyViolation.TAG),
                policy.checkReleaseAssetUrl(URI.create(base + "download/.x/a.txt")));
        assertEquals(Optional.of(PolicyViolation.PATH),
                policy.checkReleaseAssetUrl(URI.create(base + "latest/download/a.xml?x=1")));
    }

    @Test
    void testPolicyAllowsPlainHttpToExactlyOneHostAndPort() {
        UpdateDownloadPolicy test = UpdateDownloadPolicy.forTestHost(REPO, "127.0.0.1", 8080);
        String path = "/" + REPO + "/releases/download/v" + VERSION + "/" + FILE;
        assertEquals(Optional.empty(),
                test.checkDownloadUrl(URI.create("http://127.0.0.1:8080" + path), VERSION, FILE));
        assertEquals(Optional.of(PolicyViolation.PORT),
                test.checkDownloadUrl(URI.create("http://127.0.0.1:8081" + path), VERSION, FILE));
        assertEquals(Optional.of(PolicyViolation.SCHEME),
                test.checkDownloadUrl(URI.create("http://localhost:8080" + path), VERSION, FILE));
        assertEquals(Optional.of(PolicyViolation.SCHEME),
                test.checkDownloadUrl(URI.create("http://github.com" + path), VERSION, FILE));
        assertEquals(Optional.empty(), test.checkRedirect(URI.create("http://127.0.0.1:8080/x"),
                URI.create("http://127.0.0.1:8080/" + REPO + "/releases/foo")));
        assertEquals(Optional.of(PolicyViolation.REPOSITORY), test.checkRedirect(URI.create("http://127.0.0.1:8080/x"),
                URI.create("http://127.0.0.1:8080/other/repo/releases/foo")));
    }
}
