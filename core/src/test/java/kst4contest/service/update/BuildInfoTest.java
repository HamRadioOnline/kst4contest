package kst4contest.service.update;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildInfoTest {

    private static Properties props(String key, String value) {
        Properties p = new Properties();
        p.setProperty(key, value);
        return p;
    }

    @Test
    void missingResourceGivesDefaults() {
        BuildInfo info = BuildInfo.fromProperties(new Properties());
        assertEquals("0.0.0-dev", info.appVersion());
        assertEquals("HamRadioOnline/kst4contest", info.repository());
        assertEquals(URI.create("https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml"),
                info.feedUrl().orElseThrow());
        assertTrue(info.releaseKey().isEmpty());
        assertTrue(info.feedKey().isEmpty());
    }

    @Test
    void generatedResourceDefaultsToComposeVersionDev() {
        BuildInfo info = BuildInfo.current();
        assertTrue(info.appVersion().endsWith("-dev"), info.appVersion());
        assertEquals(info.appVersion().replaceAll("-dev$", ""), info.protocolVersion());
    }

    @Test
    void userAgentCarriesFullVersion() {
        assertEquals("KST4Contest/1.50.0-rc03",
                BuildInfo.fromProperties(props("appVersion", "1.50.0-rc03")).userAgent());
    }

    @Test
    void protocolVersionDropsSuffix() {
        assertEquals("1.50.0",
                BuildInfo.fromProperties(props("appVersion", "1.50.0-rc03")).protocolVersion());
    }

    @Test
    void invalidAppVersionFallsBack() {
        for (String bad : new String[]{"1.50.0|x", "1.50.0 rc", "1.50.0\nx"}) {
            assertEquals("0.0.0-dev", BuildInfo.fromProperties(props("appVersion", bad)).appVersion(), bad);
        }
    }

    @Test
    void invalidRepositoryFallsBack() {
        for (String bad : new String[]{"evil", "a/b/c"}) {
            assertEquals("HamRadioOnline/kst4contest",
                    BuildInfo.fromProperties(props("updateRepository", bad)).repository(), bad);
        }
    }

    @Test
    void httpFeedFallsBack() {
        BuildInfo info = BuildInfo.fromProperties(props("updateFeedUrl", "http://example.org/feed.xml"));
        assertEquals("https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml",
                info.feedUrl().orElseThrow().toString());
    }

    @Test
    void userInfoFeedFallsBack() {
        BuildInfo info = BuildInfo.fromProperties(props("updateFeedUrl", "https://u@h/"));
        assertEquals("https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml",
                info.feedUrl().orElseThrow().toString());
    }

    @Test
    void emptyFeedUrlMeansNone() {
        assertTrue(BuildInfo.fromProperties(props("updateFeedUrl", "")).feedUrl().isEmpty());
    }

    @Test
    void forkRepositoryDerivesUrls() {
        BuildInfo info = BuildInfo.fromProperties(props("updateRepository", "DL1ABC/kst4contest"));
        assertEquals(URI.create("https://github.com/DL1ABC/kst4contest/releases/latest/download/kst4ContestVersionInfo.xml"),
                info.fallbackFeedUrl());
        assertEquals(URI.create("https://github.com/DL1ABC/kst4contest/releases/download/v1.50.0/X.msi"),
                info.downloadUrl("1.50.0", "X.msi"));
        assertEquals(URI.create("https://github.com/DL1ABC/kst4contest/releases/tag/v1.50.0"),
                info.releasePageUrl("1.50.0"));
    }

    @Test
    void releaseAssetUrlPointsAtReleaseDownload() {
        BuildInfo info = BuildInfo.fromProperties(new Properties());
        assertEquals(URI.create("https://github.com/HamRadioOnline/kst4contest/releases/download/v1.50.0/SHA256SUMS.txt"),
                info.releaseAssetUrl("1.50.0", "SHA256SUMS.txt"));
    }

    @Test
    void brokenKeyIsEmpty() {
        BuildInfo info = BuildInfo.fromProperties(props("updateReleaseKey", "not-a-key!!"));
        assertTrue(info.releaseKey().isEmpty());
        assertTrue(BuildInfo.fromProperties(props("updateFeedKey", "AAAA")).feedKey().isEmpty());
    }

    @Test
    void validKeyIsParsed() throws Exception {
        java.security.KeyPairGenerator g = java.security.KeyPairGenerator.getInstance("Ed25519");
        String b64 = java.util.Base64.getEncoder().encodeToString(g.generateKeyPair().getPublic().getEncoded());
        assertTrue(BuildInfo.fromProperties(props("updateReleaseKey", b64)).releaseKey().isPresent());
    }
    @Test
    void addressesRefuseAVersionOutsideTheVersionRule() {
        BuildInfo info = BuildInfo.fromProperties(new Properties());
        for (String bad : new String[] {"9.9.9-../../../../attacker/evil", "1.50", "1.50.0/x", "", "1.50.0?x"}) {
            assertThrows(IllegalArgumentException.class, () -> info.releasePageUrl(bad), bad);
            assertThrows(IllegalArgumentException.class, () -> info.downloadUrl(bad, "X.msi"), bad);
            assertThrows(IllegalArgumentException.class, () -> info.releaseAssetUrl(bad, "X.msi"), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> info.releasePageUrl(null));
    }

    @Test
    void releasesPageNeedsNoVersion() {
        assertEquals(URI.create("https://github.com/DL1ABC/kst4contest/releases"),
                BuildInfo.fromProperties(props("updateRepository", "DL1ABC/kst4contest")).releasesPageUrl());
    }
}
