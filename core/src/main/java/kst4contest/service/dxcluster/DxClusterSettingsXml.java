package kst4contest.service.dxcluster;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Backwards-compatible XML storage; passwords are persisted only by explicit opt-in. */
public final class DxClusterSettingsXml {
    public static final String ELEMENT_NAME = "externalDxCluster";

    private DxClusterSettingsXml() { }

    public static DxClusterSettings read(Element parent) {
        Element settings = child(parent, ELEMENT_NAME);
        if (settings == null) return DxClusterSettings.defaults();
        List<DxClusterProfile> profiles = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Node node = settings.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element element) || !element.getTagName().equals("profile")) continue;
            boolean remember = Boolean.parseBoolean(element.getAttribute("rememberPassword"));
            try {
                Element password = child(element, "password");
                DxClusterProfile profile = new DxClusterProfile(element.getAttribute("id"),
                        element.getAttribute("name"), element.getAttribute("host"),
                        Integer.parseInt(element.getAttribute("port")), element.getAttribute("login"),
                        remember && password != null ? password.getTextContent() : "", remember);
                if (ids.add(profile.getId())) profiles.add(profile);
            } catch (IllegalArgumentException ignored) {
                // Skip malformed profiles without discarding other operator preferences.
            }
        }
        return new DxClusterSettings(Boolean.parseBoolean(settings.getAttribute("enabled")),
                !settings.hasAttribute("forwardToLoggers") || Boolean.parseBoolean(settings.getAttribute("forwardToLoggers")),
                !settings.hasAttribute("reconnect") || Boolean.parseBoolean(settings.getAttribute("reconnect")),
                settings.getAttribute("activeId"), profiles);
    }

    public static void append(Document doc, Element parent, DxClusterSettings value) {
        Element existing = child(parent, ELEMENT_NAME);
        if (existing != null) parent.removeChild(existing);
        Element settings = doc.createElement(ELEMENT_NAME);
        settings.setAttribute("enabled", Boolean.toString(value.isEnabled()));
        settings.setAttribute("forwardToLoggers", Boolean.toString(value.isForwardToLoggers()));
        settings.setAttribute("reconnect", Boolean.toString(value.isReconnect()));
        settings.setAttribute("activeId", value.getActiveId());
        for (DxClusterProfile profile : value.getProfiles()) {
            Element entry = doc.createElement("profile");
            entry.setAttribute("id", profile.getId());
            entry.setAttribute("name", profile.getName());
            entry.setAttribute("host", profile.getHost());
            entry.setAttribute("port", Integer.toString(profile.getPort()));
            entry.setAttribute("login", profile.getLogin());
            entry.setAttribute("rememberPassword", Boolean.toString(profile.isRememberPassword()));
            if (profile.isRememberPassword() && !profile.getPassword().isEmpty()) {
                Element password = doc.createElement("password");
                password.setTextContent(profile.getPassword());
                entry.appendChild(password);
            }
            settings.appendChild(entry);
        }
        parent.appendChild(settings);
    }

    private static Element child(Element parent, String name) {
        if (parent == null) return null;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && element.getTagName().equals(name)) return element;
        }
        return null;
    }
}
