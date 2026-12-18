package kst4contest.view;

import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Opens an address in whatever the desktop uses for it.
 *
 * <p>Replaces {@code Application.getHostServices().showDocument(...)}, which went away
 * with {@code extends Application}. JavaFX treated web and mail addresses alike; AWT does
 * not, so the scheme is decided here: {@code Desktop.mail} for mail, {@code Desktop.browse}
 * for everything else. A {@code browse("mailto:...")} silently opens nothing on Linux.</p>
 */
public final class ExternalDocuments {

    private static final Logger LOGGER = Logger.getLogger(ExternalDocuments.class.getName());

    private static final String MAIL_SCHEME = "mailto:";

    /** The only schemes {@link #open(String)} hands to the desktop. */
    private static final Set<String> ALLOWED_SCHEMES = Set.of("https", "http", "mailto");

    private ExternalDocuments() {
        // Utility class.
    }

    /**
     * Whether the address names a mail recipient rather than a document.
     *
     * @param address the address to classify, may be null
     * @return true when the address carries the mailto scheme
     */
    public static boolean isMailAddress(final String address) {

        if (address == null) {
            return false;
        }

        return address.trim().toLowerCase(Locale.ROOT).startsWith(MAIL_SCHEME);
    }

    /**
     * Whether the desktop may be asked to open this address at all.
     *
     * <p>Only web and mail addresses qualify. Anything else ({@code file:}, {@code smb:},
     * custom protocol handlers, {@code javascript:}) would let a crafted address, for
     * example one read from a feed, start something other than a browser or mail client.</p>
     *
     * @param target the address to check, may be null
     * @return true for {@code https}, {@code http} and {@code mailto}
     */
    public static boolean isAllowed(final URI target) {

        if (target == null || target.getScheme() == null) {
            return false;
        }

        return ALLOWED_SCHEMES.contains(target.getScheme().toLowerCase(Locale.ROOT));
    }

    /**
     * Opens a directory in the system file manager.
     *
     * <p>Directories only: {@code Desktop.open} on a file would execute or open it with
     * whatever is associated, which is not what a "show the folder" action means.</p>
     *
     * <p>Never throws, but may block: {@code Desktop.open} can wait on the file manager.
     * Call it off the event thread.</p>
     *
     * @param folder the directory to show, may be null
     * @return true if the desktop accepted the request
     */
    public static boolean openFolder(final Path folder) {

        if (folder == null) {
            return false;
        }

        try {
            if (!Files.isDirectory(folder)
                    || !Desktop.isDesktopSupported()
                    || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                return false;
            }

            Desktop.getDesktop().open(folder.toFile());
            return true;
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Could not open folder " + folder, e);
            return false;
        }
    }

    /**
     * Opens the address, or logs why it could not be opened.
     *
     * <p>A failure here is never worth terminating anything: the operator asked for a web
     * page, not for a state change.</p>
     *
     * @param address an http/https address or a mailto address, may be null
     */
    public static void open(final String address) {

        if (address == null || address.isBlank()) {
            return;
        }

        try {
            URI target = URI.create(address.trim());

            if (!isAllowed(target)) {
                LOGGER.log(Level.WARNING, "Refused to open an address with an unsupported scheme: {0}", address);
                return;
            }

            if (!Desktop.isDesktopSupported()) {
                LOGGER.log(Level.WARNING, "No desktop integration available for {0}", address);
                return;
            }

            Desktop desktop = Desktop.getDesktop();

            if (isMailAddress(address)) {
                desktop.mail(target);
            } else {
                desktop.browse(target);
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Could not open " + address, e);
        }
    }
}
