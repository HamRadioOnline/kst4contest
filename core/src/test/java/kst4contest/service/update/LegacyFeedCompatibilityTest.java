package kst4contest.service.update;

import kst4contest.model.UpdateInformation;
import kst4contest.service.update.model.ParsedUpdateFeed;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards old clients: they look up these tags by descendant search, so the extended feed
 * must give them exactly what the legacy feed gave.
 */
class LegacyFeedCompatibilityTest {

    private static final List<String> LEGACY_TAGS = List.of("latestVersion", "versionNumber", "semanticVersion",
            "adminMessage", "majorChanges", "latestVersionPathOnWebserver", "changeLog", "bug");

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = LegacyFeedCompatibilityTest.class.getResourceAsStream("/update/" + name)) {
            return in.readAllBytes();
        }
    }

    private static Document document(String name) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(LegacyFeedCompatibilityTest.class.getResourceAsStream("/update/" + name));
    }

    private static List<String> texts(Document doc, String tag) {
        List<String> result = new ArrayList<>();
        NodeList nodes = doc.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add(nodes.item(i).getTextContent());
        }
        return result;
    }

    private static boolean insideUpdatePackages(Node node) {
        for (Node p = node.getParentNode(); p != null; p = p.getParentNode()) {
            if ("updatePackages".equals(p.getNodeName())) {
                return true;
            }
        }
        return false;
    }

    @Test
    void legacyTagsUnchangedInExtendedFeed() throws Exception {
        Document legacy = document("feed-1.44-legacy.xml");
        Document extended = document("feed-extended.xml");
        for (String tag : LEGACY_TAGS) {
            assertEquals(texts(legacy, tag), texts(extended, tag), tag);
            NodeList nodes = extended.getElementsByTagName(tag);
            for (int i = 0; i < nodes.getLength(); i++) {
                assertFalse(insideUpdatePackages(nodes.item(i)), tag + " inside <updatePackages>");
            }
        }
    }

    @Test
    void legacyFeedParses() throws IOException {
        ParsedUpdateFeed parsed = UpdateFeedParser.parse(resource("feed-1.44-legacy.xml"));
        assertFalse(parsed.isEmpty());
        assertTrue(parsed.packages().isEmpty());

        UpdateInformation info = parsed.information();
        assertEquals(1.44, info.getLatestVersionNumberOnServer());
        assertEquals("1.44.0", info.getLatestSemanticVersionOnServer());
        assertEquals("", info.getAdminMessage());
        assertEquals("https://github.com/HamRadioOnline/kst4contest/releases/tag/v1.44.0",
                info.getLatestVersionPathOnWebserver());
        assertTrue(info.getMajorChanges().startsWith("- [FEATURE] grouping at the map..."));

        // Expected values captured from UpdateChecker.parseUpdateXMLFile() on the same feed.
        assertEquals(33, info.getChangeLog().size());
        assertArrayEquals(new String[] {"1.44.0", "Date: 2026-09-04", "Desc: Release v1.44.0", "Added: ",
                "Changed: - Serialize Flatpak repo publishes to prevent non-fast-forward push failures by "
                        + "@Rsclub22 with @Copilot in https://github.com/praktimarc/kst4contest/pull/88",
                "Fixed: ", "Removed: "}, info.getChangeLog().get(0));
        assertArrayEquals(new String[] {"0.1", "Date: 2022-09",
                "Desc: Primary architecture of the chat, message bus system for handling the message queues",
                "Added: ", "Changed: ", "Fixed: ", "Removed: "}, info.getChangeLog().get(32));

        assertEquals(19, info.getBugList().size());
        assertArrayEquals(new String[] {
                "\nstations like ol7c-7 and ol7c-2 will not be marked as worked if only \"ol7c\"\n"
                        + "is in the log. Need to interprete that. May ignore suffix starting with \"-\"",
                "State: solved", ""}, info.getBugList().get(0));
        assertArrayEquals(new String[] {"rightclick-textsnippets arent available in cq-table", "State: solved", ""},
                info.getBugList().get(18));
    }
}
