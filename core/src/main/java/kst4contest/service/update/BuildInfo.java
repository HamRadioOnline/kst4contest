package kst4contest.service.update;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.PublicKey;
import java.util.Optional;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Build-time values baked into the JAR by the {@code generateBuildInfo} Gradle task.
 * Invalid values never abort startup: they fall back to a safe default and are logged.
 */
public final class BuildInfo {

    private static final Logger LOG = Logger.getLogger(BuildInfo.class.getName());

    static final String RESOURCE = "/kst4contest/build-info.properties";
    static final String DEFAULT_VERSION = "0.0.0-dev";
    static final String DEFAULT_REPOSITORY = "HamRadioOnline/kst4contest";
    static final String DEFAULT_FEED_URL = "https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml";
    private static final String FEED_FILE = "kst4ContestVersionInfo.xml";

    private final String appVersion;
    private final String repository;
    private final URI feedUrl;
    private final PublicKey releaseKey;
    private final PublicKey feedKey;

    private BuildInfo(String appVersion, String repository, URI feedUrl,
                      PublicKey releaseKey, PublicKey feedKey) {
        this.appVersion = appVersion;
        this.repository = repository;
        this.feedUrl = feedUrl;
        this.releaseKey = releaseKey;
        this.feedKey = feedKey;
    }

    private static final class Holder {
        static final BuildInfo INSTANCE = load();
    }

    /** The values of the running build, loaded once. */
    public static BuildInfo current() {
        return Holder.INSTANCE;
    }

    private static BuildInfo load() {
        Properties p = new Properties();
        try (InputStream in = BuildInfo.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                p.load(in);
            } else {
                LOG.warning("build-info.properties missing, using defaults");
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "build-info.properties unreadable, using defaults", e);
        }
        return fromProperties(p);
    }

    static BuildInfo fromProperties(Properties p) {
        String version = p.getProperty("appVersion", DEFAULT_VERSION).trim();
        if (!UpdateLimits.APP_VERSION.matcher(version).matches()) {
            LOG.warning("Invalid appVersion, using default");
            version = DEFAULT_VERSION;
        }
        String repo = p.getProperty("updateRepository", DEFAULT_REPOSITORY).trim();
        if (!UpdateLimits.REPOSITORY.matcher(repo).matches()) {
            LOG.warning("Invalid updateRepository, using default");
            repo = DEFAULT_REPOSITORY;
        }
        URI feed = null;
        String feedRaw = p.getProperty("updateFeedUrl", DEFAULT_FEED_URL).trim();
        if (!feedRaw.isEmpty()) {
            feed = parseHttpsUri(feedRaw);
            if (feed == null) {
                LOG.warning("Invalid updateFeedUrl, using default");
                feed = URI.create(DEFAULT_FEED_URL);
            }
        }
        return new BuildInfo(version, repo, feed,
                parseKey(p.getProperty("updateReleaseKey", ""), "updateReleaseKey"),
                parseKey(p.getProperty("updateFeedKey", ""), "updateFeedKey"));
    }

    private static URI parseHttpsUri(String raw) {
        try {
            URI uri = new URI(raw);
            if ("https".equals(uri.getScheme()) && uri.getUserInfo() == null
                    && uri.getHost() != null && !uri.getHost().isEmpty()) {
                return uri;
            }
        } catch (URISyntaxException ignored) {
            // falls through to null
        }
        return null;
    }

    private static PublicKey parseKey(String base64, String name) {
        if (base64.isBlank()) {
            return null;
        }
        Optional<PublicKey> key = UpdateSignatureVerifier.parsePublicKey(base64);
        if (key.isEmpty()) {
            LOG.warning(name + " is not a valid Ed25519 public key, ignoring it");
        }
        return key.orElse(null);
    }

    /** Full version including a pre-release suffix, e.g. {@code 1.50.0-rc03}. */
    public String appVersion() {
        return appVersion;
    }

    /** Version without suffix, used for the ON4KST login and auto-answer text. */
    public String protocolVersion() {
        int dash = appVersion.indexOf('-');
        return dash < 0 ? appVersion : appVersion.substring(0, dash);
    }

    public String userAgent() {
        return "KST4Contest/" + appVersion;
    }

    public String repository() {
        return repository;
    }

    /** The configured feed; empty when the build disabled the primary feed. */
    public Optional<URI> feedUrl() {
        return Optional.ofNullable(feedUrl);
    }

    public URI fallbackFeedUrl() {
        return URI.create("https://github.com/" + repository + "/releases/latest/download/" + FEED_FILE);
    }

    /** The release list of the repository; needs no version, so nothing from a feed enters it. */
    public URI releasesPageUrl() {
        return URI.create("https://github.com/" + repository + "/releases");
    }

    /**
     * The page of one release.
     *
     * @throws IllegalArgumentException if {@code version} breaks {@link UpdateLimits#APP_VERSION}
     */
    public URI releasePageUrl(String version) {
        return URI.create("https://github.com/" + repository + "/releases/tag/v" + checkedVersion(version));
    }

    /**
     * The download address of one release asset.
     *
     * @throws IllegalArgumentException if {@code version} breaks {@link UpdateLimits#APP_VERSION}
     */
    public URI downloadUrl(String version, String fileName) {
        return URI.create("https://github.com/" + repository + "/releases/download/v" + checkedVersion(version)
                + "/" + fileName);
    }

    /** A version from a feed is data: it reaches an address only when it is a plain version number. */
    private static String checkedVersion(String version) {
        if (version == null || !UpdateLimits.APP_VERSION.matcher(version).matches()) {
            throw new IllegalArgumentException("Invalid release version");
        }
        return version;
    }

    public URI releaseAssetUrl(String version, String fileName) {
        return downloadUrl(version, fileName);
    }

    public Optional<PublicKey> releaseKey() {
        return Optional.ofNullable(releaseKey);
    }

    public Optional<PublicKey> feedKey() {
        return Optional.ofNullable(feedKey);
    }
}
