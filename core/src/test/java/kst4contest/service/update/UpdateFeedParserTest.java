package kst4contest.service.update;

import kst4contest.model.UpdateInformation;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.ParsedUpdateFeed;
import kst4contest.service.update.model.UpdatePackageInfo;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateFeedParserTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = UpdateFeedParserTest.class.getResourceAsStream("/update/" + name)) {
            return in.readAllBytes();
        }
    }

    private static ParsedUpdateFeed parseText(String xml) {
        return UpdateFeedParser.parse(xml.getBytes(StandardCharsets.UTF_8));
    }

    private static String feed(String blockAttributes, String packages) {
        return "<praktiKST><latestVersion><versionNumber>1.50</versionNumber>"
                + "<semanticVersion>1.50.0</semanticVersion><adminMessage></adminMessage>"
                + "<majorChanges></majorChanges><latestVersionPathOnWebserver>x</latestVersionPathOnWebserver>"
                + "</latestVersion><updatePackages " + blockAttributes + ">" + packages + "</updatePackages></praktiKST>";
    }

    private static String pkg(String type, String arch, String fileName, String size) {
        return "<updatePackage><packageType>" + type + "</packageType><architecture>" + arch
                + "</architecture><fileName>" + fileName + "</fileName><fileSizeBytes>" + size
                + "</fileSizeBytes></updatePackage>";
    }

    private static final String GOOD_MSI = pkg("windows-msi", "x86_64", "KST4Contest-v1.50.0-windows-x64.msi", "1000");

    @Test
    void extendedFeedAnyOrder() throws IOException {
        for (String name : List.of("feed-extended.xml", "feed-extended-reordered.xml")) {
            ParsedUpdateFeed parsed = UpdateFeedParser.parse(resource(name));
            assertFalse(parsed.isEmpty(), name);
            assertEquals("1.44.0", parsed.information().getLatestSemanticVersionOnServer(), name);
            assertEquals(2, parsed.packages().size(), name);
            UpdatePackageInfo msi = parsed.packages().stream()
                    .filter(p -> p.packageType() == PackageType.WINDOWS_MSI).findFirst().orElseThrow();
            assertEquals("x86_64", msi.architecture());
            assertEquals("KST4Contest-v1.44.0-windows-x64.msi", msi.fileName());
            assertEquals(142335488L, msi.fileSizeBytes());
            UpdatePackageInfo dmg = parsed.packages().stream()
                    .filter(p -> p.packageType() == PackageType.MACOS_DMG).findFirst().orElseThrow();
            assertEquals("arm64", dmg.architecture());
            assertEquals(151000000L, dmg.fileSizeBytes());
        }
    }

    @Test
    void changeLogWithEightChildrenDoesNotThrow() {
        ParsedUpdateFeed parsed = parseText("<praktiKST><latestVersion><versionNumber>1.5</versionNumber>"
                + "<semanticVersion>1.5.0</semanticVersion></latestVersion><changeLog>"
                + "<changedVersionNumber>1.5.0</changedVersionNumber><date>2026-01-01</date>"
                + "<description>d</description><added>a</added><changed>c</changed><fixed>f</fixed>"
                + "<removed>r</removed><surprise>x</surprise></changeLog></praktiKST>");
        assertFalse(parsed.isEmpty());
        assertEquals(1, parsed.information().getChangeLog().size());
        assertArrayEquals(
                new String[] {"1.5.0", "Date: 2026-01-01", "Desc: d", "Added: a", "Changed: c", "Fixed: f", "Removed: r"},
                parsed.information().getChangeLog().get(0));
    }

    @Test
    void brokenXmlIsEmpty() throws IOException {
        assertTrue(UpdateFeedParser.parse(resource("feed-broken.xml")).isEmpty());
        assertTrue(UpdateFeedParser.parse(new byte[0]).isEmpty());
        assertTrue(UpdateFeedParser.parse(null).isEmpty());
        assertTrue(UpdateFeedParser.parse("<praktiKST/>".getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void xxeNotExpanded() throws IOException {
        ParsedUpdateFeed parsed = UpdateFeedParser.parse(resource("feed-xxe.xml"));
        assertTrue(parsed.isEmpty());
        assertEquals("", parsed.information().getAdminMessage());
    }

    @Test
    void unknownFormatVersionDropsBlock() {
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"2\" semanticVersion=\"1.50.0\"", GOOD_MSI));
        assertFalse(parsed.isEmpty());
        assertEquals("1.50.0", parsed.information().getLatestSemanticVersionOnServer());
        assertTrue(parsed.packages().isEmpty());
    }

    @Test
    void blockVersionMismatchDropsBlock() {
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"1\" semanticVersion=\"1.50.1\"", GOOD_MSI));
        assertFalse(parsed.isEmpty());
        assertTrue(parsed.packages().isEmpty());
    }

    @Test
    void duplicatePackageDropsBlock() {
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"1\" semanticVersion=\"1.50.0\"",
                GOOD_MSI + pkg("windows-msi", "x86_64", "KST4Contest-v1.50.0-other.msi", "2000")
                        + pkg("macos-dmg", "arm64", "KST4Contest-v1.50.0-macos-arm64.dmg", "3000")));
        assertTrue(parsed.packages().isEmpty());
    }

    @Test
    void invalidPackageEntryIgnored() {
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"1\" semanticVersion=\"1.50.0\"",
                GOOD_MSI
                        + pkg("macos-dmg", "arm64", "../evil.dmg", "1000")
                        + pkg("macos-dmg", "x86_64", "KST4Contest-v1.50.0-macos-x86_64.dmg", "0")
                        + pkg("linux-appimage", "x86_64", "big.AppImage", "1073741824")
                        + pkg("linux-appimage", "arm64", "KST4Contest-v1.50.0-linux.msi", "1000")
                        + pkg("beos-pkg", "x86_64", "KST4Contest-v1.50.0.pkg", "1000")
                        + pkg("macos-dmg", "x86_64", "KST4Contest-v1.50.0-macos-x86_64.dmg", "12abc")));
        assertEquals(1, parsed.packages().size());
        assertEquals(PackageType.WINDOWS_MSI, parsed.packages().get(0).packageType());
    }

    @Test
    void whitespaceAroundLatestSemanticVersionKeepsBlock() {
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"1\" semanticVersion=\"1.44.0\"", GOOD_MSI)
                .replace("<semanticVersion>1.50.0</semanticVersion>", "<semanticVersion> 1.44.0 </semanticVersion>"));
        assertEquals(1, parsed.packages().size());
    }

    @Test
    void missingBlockGivesNoPackages() {
        ParsedUpdateFeed parsed = parseText("<praktiKST><latestVersion><versionNumber>1.5</versionNumber>"
                + "<semanticVersion>1.5.0</semanticVersion></latestVersion></praktiKST>");
        assertTrue(parsed.packages().isEmpty());
        assertFalse(parsed.isEmpty());
    }

    @Test
    void informationDefaultsWhenEmpty() {
        UpdateInformation info = ParsedUpdateFeed.empty().information();
        assertEquals("", info.getLatestSemanticVersionOnServer());
    }
    @Test
    void semanticVersionOutsideTheVersionRuleIsAbsentAndDropsThePackages() {
        // A feed must not smuggle a path into the release page or download address (spec 1d).
        String evil = "9.9.9-../../../../attacker/evil";
        ParsedUpdateFeed parsed = parseText(feed("formatVersion=\"1\" semanticVersion=\"" + evil + "\"", GOOD_MSI)
                .replace("<semanticVersion>1.50.0</semanticVersion>", "<semanticVersion>" + evil + "</semanticVersion>"));
        assertFalse(parsed.isEmpty(), "the numeric version still carries a hint");
        assertEquals("", parsed.information().getLatestSemanticVersionOnServer());
        assertFalse(parsed.information().hasSemanticVersion());
        assertTrue(parsed.packages().isEmpty());
    }

    @Test
    void semanticVersionWithSpacesOrSlashesIsAbsent() {
        for (String bad : List.of("1.50", "1.50.0/x", "1.50.0 beta", "v1.50.0", "1.50.0-")) {
            ParsedUpdateFeed parsed = parseText("<praktiKST><latestVersion><versionNumber>1.50</versionNumber>"
                    + "<semanticVersion>" + bad + "</semanticVersion></latestVersion></praktiKST>");
            assertFalse(parsed.information().hasSemanticVersion(), bad);
        }
    }

    @Test
    void latestVersionWithoutAnyUsableVersionIsEmpty() {
        // A signed but hollow feed is no answer: the client keeps its cache and tries the fallback.
        assertTrue(parseText("<praktiKST><latestVersion/></praktiKST>").isEmpty());
        assertTrue(parseText("<praktiKST><latestVersion><versionNumber>x</versionNumber>"
                + "<semanticVersion>../evil</semanticVersion></latestVersion></praktiKST>").isEmpty());
        assertTrue(parseText("<praktiKST><latestVersion><versionNumber>0</versionNumber>"
                + "</latestVersion></praktiKST>").isEmpty());
        assertTrue(parseText("<praktiKST><latestVersion><versionNumber>NaN</versionNumber>"
                + "</latestVersion></praktiKST>").isEmpty());
    }

    @Test
    void numericVersionAloneStillParses() {
        ParsedUpdateFeed parsed = parseText("<praktiKST><latestVersion><versionNumber>1.44</versionNumber>"
                + "</latestVersion></praktiKST>");
        assertFalse(parsed.isEmpty());
        assertEquals(1.44, parsed.information().getLatestVersionNumberOnServer(), 1e-9);
    }

    @Test
    void semanticVersionAloneStillParses() {
        ParsedUpdateFeed parsed = parseText("<praktiKST><latestVersion><semanticVersion>1.50.1</semanticVersion>"
                + "</latestVersion></praktiKST>");
        assertFalse(parsed.isEmpty());
        assertEquals("1.50.1", parsed.information().getLatestSemanticVersionOnServer());
    }
}
