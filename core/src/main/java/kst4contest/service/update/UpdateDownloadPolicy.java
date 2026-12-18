package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;
import kst4contest.service.update.model.UpdatePackageInfo;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/**
 * URL, redirect, file name and size rules for everything the update downloads. Every check
 * returns the violated rule or an empty result; nothing here performs I/O.
 */
public final class UpdateDownloadPolicy {

    /** The rule a URL, redirect or package announcement broke. */
    public enum PolicyViolation {
        SCHEME, USER_INFO, PORT, HOST, PATH, REPOSITORY, TAG, FILE_NAME, EXTENSION, SIZE, PACKAGE_TYPE,
        TOO_MANY_REDIRECTS
    }

    private static final String GITHUB_HOST = "github.com";

    private final String repository;
    private final String testHost;
    private final int testPort;

    private UpdateDownloadPolicy(String repository, String testHost, int testPort) {
        this.repository = repository;
        this.testHost = testHost;
        this.testPort = testPort;
    }

    /** The policy of the shipped application: HTTPS to the allowlisted hosts only. */
    public static UpdateDownloadPolicy production(String repository) {
        return new UpdateDownloadPolicy(repository, null, -1);
    }

    /**
     * Test policy: additionally allows plain HTTP to exactly {@code host:port}, which is treated
     * like {@code github.com} for path checks.
     */
    public static UpdateDownloadPolicy forTestHost(String repository, String host, int port) {
        return new UpdateDownloadPolicy(repository, host, port);
    }

    /** File name structure plus, when the type has one, its extension. */
    public static boolean isValidFileName(String name, PackageType type) {
        if (name == null || !UpdateLimits.FILE_NAME.matcher(name).matches()) {
            return false;
        }
        String extension = type.fileExtension();
        return extension == null || name.endsWith(extension);
    }

    /** Checks the announced package against the installed type, the file name rules and the size window. */
    public Optional<PolicyViolation> checkPackage(UpdatePackageInfo p, PackageType installed) {
        if (!installed.allowsDownload() || !p.packageType().allowsDownload()
                || p.packageType() != installed.feedPackage()) {
            return Optional.of(PolicyViolation.PACKAGE_TYPE);
        }
        if (p.fileSizeBytes() <= 0 || p.fileSizeBytes() >= UpdateLimits.MAX_PACKAGE_BYTES_EXCLUSIVE) {
            return Optional.of(PolicyViolation.SIZE);
        }
        String name = p.fileName();
        if (name == null || !UpdateLimits.FILE_NAME.matcher(name).matches()) {
            return Optional.of(PolicyViolation.FILE_NAME);
        }
        if (!isValidFileName(name, p.packageType())) {
            return Optional.of(PolicyViolation.EXTENSION);
        }
        return Optional.empty();
    }

    /** The package URL must be exactly {@code /<repo>/releases/download/v<version>/<fileName>} on GitHub. */
    public Optional<PolicyViolation> checkDownloadUrl(URI uri, String version, String fileName) {
        Optional<PolicyViolation> structural = checkStructure(uri, false);
        if (structural.isPresent()) {
            return structural;
        }
        String[] seg = uri.getRawPath().split("/", -1);
        if (seg.length != 7 || !seg[3].equals("releases") || !seg[4].equals("download")) {
            return repositoryOrPath(seg);
        }
        if (!repositoryMatches(seg)) {
            return Optional.of(PolicyViolation.REPOSITORY);
        }
        if (!seg[5].equals("v" + version)) {
            return Optional.of(PolicyViolation.TAG);
        }
        if (!seg[6].equals(fileName) || !UpdateLimits.FILE_NAME.matcher(fileName).matches()) {
            return Optional.of(PolicyViolation.FILE_NAME);
        }
        return Optional.empty();
    }

    /**
     * Accepts {@code /<repo>/releases/download/<tag>/<name>} and
     * {@code /<repo>/releases/latest/download/<name>} on GitHub, for checksums, signatures and the fallback feed.
     */
    public Optional<PolicyViolation> checkReleaseAssetUrl(URI uri) {
        Optional<PolicyViolation> structural = checkStructure(uri, false);
        if (structural.isPresent()) {
            return structural;
        }
        String[] seg = uri.getRawPath().split("/", -1);
        if (seg.length != 7 || !seg[3].equals("releases")) {
            return repositoryOrPath(seg);
        }
        if (!repositoryMatches(seg)) {
            return Optional.of(PolicyViolation.REPOSITORY);
        }
        if (seg[4].equals("download")) {
            if (!UpdateLimits.FILE_NAME.matcher(seg[5]).matches()) {
                return Optional.of(PolicyViolation.TAG);
            }
        } else if (!(seg[4].equals("latest") && seg[5].equals("download"))) {
            return Optional.of(PolicyViolation.PATH);
        }
        if (!UpdateLimits.FILE_NAME.matcher(seg[6]).matches()) {
            return Optional.of(PolicyViolation.FILE_NAME);
        }
        return Optional.empty();
    }

    /**
     * Redirect rule: within GitHub the path must stay under {@code /<repo>/releases/}; any other host is
     * only the release asset CDN, over HTTPS, with any path.
     */
    public Optional<PolicyViolation> checkRedirect(URI from, URI to) {
        Optional<PolicyViolation> structural = checkStructure(to, true);
        if (structural.isPresent()) {
            return structural;
        }
        if (!isRepositoryHost(to.getHost())) {
            return Optional.empty();
        }
        String path = to.getRawPath();
        if (containsTraversal(path)) {
            return Optional.of(PolicyViolation.PATH);
        }
        String prefix = "/" + repository + "/releases/";
        if (path == null || !path.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return Optional.of(PolicyViolation.REPOSITORY);
        }
        return Optional.empty();
    }

    /** Scheme, user info and port of a request's first URL; its host is the caller's business. */
    Optional<PolicyViolation> checkInitialUri(URI uri) {
        return checkSchemeUserInfoPort(uri);
    }

    private Optional<PolicyViolation> repositoryOrPath(String[] seg) {
        if (seg.length >= 3 && !repositoryMatches(seg)) {
            return Optional.of(PolicyViolation.REPOSITORY);
        }
        return Optional.of(PolicyViolation.PATH);
    }

    private boolean repositoryMatches(String[] seg) {
        return (seg[1] + "/" + seg[2]).equals(repository);
    }

    private Optional<PolicyViolation> checkStructure(URI uri, boolean redirect) {
        Optional<PolicyViolation> basic = checkSchemeUserInfoPort(uri);
        if (basic.isPresent()) {
            return basic;
        }
        String host = uri.getHost();
        boolean hostAllowed = isRepositoryHost(host)
                || (redirect && host != null && UpdateLimits.ALLOWED_HOSTS.contains(host.toLowerCase(Locale.ROOT)));
        if (!hostAllowed) {
            return Optional.of(PolicyViolation.HOST);
        }
        if (redirect) {
            return Optional.empty();
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || containsTraversal(uri.getRawPath())) {
            return Optional.of(PolicyViolation.PATH);
        }
        return Optional.empty();
    }

    private Optional<PolicyViolation> checkSchemeUserInfoPort(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        boolean testTarget = isTestHost(host);
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean http = "http".equalsIgnoreCase(scheme);
        if (!https && !(http && testTarget)) {
            return Optional.of(PolicyViolation.SCHEME);
        }
        if (uri.getRawUserInfo() != null) {
            return Optional.of(PolicyViolation.USER_INFO);
        }
        int port = uri.getPort();
        boolean portOk = testTarget ? port == testPort : (port == -1 || port == 443);
        if (!portOk) {
            return Optional.of(PolicyViolation.PORT);
        }
        return Optional.empty();
    }

    private boolean isTestHost(String host) {
        return testHost != null && testHost.equalsIgnoreCase(host);
    }

    /** {@code github.com}, or the test host: the hosts whose paths are repository-scoped. */
    private boolean isRepositoryHost(String host) {
        return host != null && (GITHUB_HOST.equalsIgnoreCase(host) || isTestHost(host));
    }

    private static boolean containsTraversal(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return true;
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("\\")) {
            return true;
        }
        for (String segment : rawPath.split("/", -1)) {
            if (segment.equals("..") || segment.equals(".")) {
                return true;
            }
        }
        return false;
    }
}
