package kst4contest.service.update;

import kst4contest.model.UpdateInformation;
import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.ParsedUpdateFeed;
import kst4contest.service.update.model.UpdatePackageInfo;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Parses the version feed. Elements are read by name, never by position, so the feed may grow
 * new children without breaking this parser. The old element lookups stay descendant-based so
 * that old and new clients see the same legacy data.
 */
public final class UpdateFeedParser {

    private static final String SUPPORTED_FORMAT_VERSION = "1";

    private UpdateFeedParser() {
    }

    /**
     * Parses the feed; never throws. Unreadable input, a missing {@code <latestVersion>} and one without a valid
     * semantic or a positive numeric version give {@link ParsedUpdateFeed#empty()}.
     */
    public static ParsedUpdateFeed parse(byte[] xml) {
        if (xml == null || xml.length == 0 || xml.length > UpdateLimits.MAX_FEED_BYTES) {
            return ParsedUpdateFeed.empty();
        }
        try {
            Document doc = newBuilder().parse(new ByteArrayInputStream(xml));
            NodeList latestNodes = doc.getElementsByTagName("latestVersion");
            if (latestNodes.getLength() == 0) {
                return ParsedUpdateFeed.empty();
            }
            UpdateInformation info = new UpdateInformation();
            readLatestVersion(info, (Element) latestNodes.item(0));
            if (!info.hasSemanticVersion() && !isUsableNumber(info.getLatestVersionNumberOnServer())) {
                // Signed but hollow: no version to compare, so this feed is no answer at all.
                return ParsedUpdateFeed.empty();
            }
            info.setChangeLog(readChangeLog(doc));
            info.setBugList(readBugs(doc));
            List<UpdatePackageInfo> packages =
                    readPackages(doc.getDocumentElement(), info.getLatestSemanticVersionOnServer());
            return new ParsedUpdateFeed(info, packages);
        } catch (Exception e) {
            return ParsedUpdateFeed.empty();
        }
    }

    private static DocumentBuilder newBuilder() throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        DocumentBuilder builder = dbf.newDocumentBuilder();
        // Silent handler: the default one prints "[Fatal Error]" to stderr; parse() already reports failure.
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {
            }

            @Override
            public void error(SAXParseException e) {
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXException {
                throw e;
            }
        });
        return builder;
    }

    private static void readLatestVersion(UpdateInformation info, Element latest) {
        String versionNumber = descendantText(latest, "versionNumber");
        try {
            info.setLatestVersionNumberOnServer(Double.parseDouble(versionNumber.trim()));
        } catch (NumberFormatException e) {
            // keep the default 0.0; the semantic version may still be usable
        }
        // A version outside the rule counts as absent: it would otherwise reach the release page and the
        // download address, and only a plain version number may (spec 1d).
        String semantic = descendantText(latest, "semanticVersion").trim();
        info.setLatestSemanticVersionOnServer(UpdateLimits.APP_VERSION.matcher(semantic).matches() ? semantic : "");
        info.setAdminMessage(descendantText(latest, "adminMessage"));
        info.setMajorChanges(descendantText(latest, "majorChanges"));
        info.setLatestVersionPathOnWebserver(descendantText(latest, "latestVersionPathOnWebserver"));
    }

    private static boolean isUsableNumber(double versionNumber) {
        return Double.isFinite(versionNumber) && versionNumber > 0;
    }

    private static ArrayList<String[]> readChangeLog(Document doc) {
        String[] prefixes = {"", "Date: ", "Desc: ", "Added: ", "Changed: ", "Fixed: ", "Removed: "};
        String[] names = {"changedVersionNumber", "date", "description", "added", "changed", "fixed", "removed"};
        ArrayList<String[]> rows = new ArrayList<>();
        NodeList entries = doc.getElementsByTagName("changeLog");
        for (int i = 0; i < entries.getLength(); i++) {
            Element entry = (Element) entries.item(i);
            String[] row = new String[names.length];
            for (int c = 0; c < names.length; c++) {
                row[c] = prefixes[c] + readChildText(entry, names[c]);
            }
            rows.add(row);
        }
        return rows;
    }

    private static ArrayList<String[]> readBugs(Document doc) {
        ArrayList<String[]> rows = new ArrayList<>();
        NodeList entries = doc.getElementsByTagName("bug");
        for (int i = 0; i < entries.getLength(); i++) {
            Element entry = (Element) entries.item(i);
            rows.add(new String[] {
                    readChildText(entry, "bugdescription"),
                    "State: " + readChildText(entry, "state"),
                    ""});
        }
        return rows;
    }

    private static List<UpdatePackageInfo> readPackages(Element root, String latestSemanticVersion) {
        Element block = firstChild(root, "updatePackages");
        if (block == null) {
            return List.of();
        }
        if (!SUPPORTED_FORMAT_VERSION.equals(block.getAttribute("formatVersion"))
                || latestSemanticVersion.trim().isEmpty()
                || !latestSemanticVersion.trim().equals(block.getAttribute("semanticVersion").trim())) {
            return List.of();
        }
        List<UpdatePackageInfo> packages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Node n = block.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE || !"updatePackage".equals(n.getNodeName())) {
                continue;
            }
            UpdatePackageInfo entry = readPackage((Element) n);
            if (entry == null) {
                continue;
            }
            if (!seen.add(entry.packageType().feedId() + "/" + entry.architecture())) {
                return List.of();
            }
            packages.add(entry);
        }
        return packages;
    }

    /** Returns the validated entry, or {@code null} when it must be ignored. */
    private static UpdatePackageInfo readPackage(Element element) {
        PackageType type = PackageType.fromFeedId(readChildText(element, "packageType").trim());
        if (type == PackageType.UNKNOWN) {
            return null;
        }
        String architecture = readChildText(element, "architecture").trim();
        String fileName = readChildText(element, "fileName").trim();
        if (architecture.isEmpty() || !UpdateLimits.FILE_NAME.matcher(fileName).matches()) {
            return null;
        }
        if (type.fileExtension() != null && !fileName.endsWith(type.fileExtension())) {
            return null;
        }
        long size;
        try {
            size = Long.parseLong(readChildText(element, "fileSizeBytes").trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (size <= 0 || size >= UpdateLimits.MAX_PACKAGE_BYTES_EXCLUSIVE) {
            return null;
        }
        return new UpdatePackageInfo(type, architecture, fileName, size);
    }

    private static Element firstChild(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && name.equals(n.getNodeName())) {
                return (Element) n;
            }
        }
        return null;
    }

    /** Text of the first direct child with the given name, or an empty string. */
    private static String readChildText(Element parent, String name) {
        Element child = firstChild(parent, name);
        return child == null ? "" : child.getTextContent();
    }

    private static String descendantText(Element parent, String name) {
        NodeList nodes = parent.getElementsByTagName(name);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }
}
