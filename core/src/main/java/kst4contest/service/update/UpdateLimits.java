package kst4contest.service.update;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Hard limits, validation patterns and the host allowlist of the in-app update.
 * Everything that crosses a trust boundary is checked against these values.
 */
public final class UpdateLimits {

    /** Maximum size of the version feed XML. */
    public static final long MAX_FEED_BYTES = 2L * 1024 * 1024;
    /** Maximum size of a detached signature file. */
    public static final long MAX_SIGNATURE_BYTES = 1024;
    /** Maximum size of {@code SHA256SUMS.txt}. */
    public static final long MAX_CHECKSUMS_BYTES = 64L * 1024;
    /** Exclusive upper bound for a downloaded package. */
    public static final long MAX_PACKAGE_BYTES_EXCLUSIVE = 1024L * 1024 * 1024;

    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    /** Maximum time without any received byte. */
    public static final Duration STALL_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration TOTAL_TIMEOUT = Duration.ofMinutes(30);

    public static final int MAX_REDIRECTS = 5;

    /**
     * Release asset file names; no path separators, no leading dot, and no Windows device name
     * ({@code CON}, {@code PRN}, {@code AUX}, {@code NUL}, {@code COM1}-{@code COM9}, {@code LPT1}-{@code LPT9})
     * as the stem, in any case and with any extension.
     */
    public static final Pattern FILE_NAME = Pattern.compile(
            "^(?!(?i:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\.|$))[A-Za-z0-9][A-Za-z0-9._-]{0,119}$");
    /** Application version, optionally with a pre-release suffix. */
    public static final Pattern APP_VERSION = Pattern.compile("^[0-9]+\\.[0-9]+\\.[0-9]+(-[A-Za-z0-9.]+)?$");
    /** GitHub repository in {@code owner/name} form. */
    public static final Pattern REPOSITORY = Pattern.compile("^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$");

    /** Hosts a download may contact, including after redirects (checked 2026-12-18). */
    public static final List<String> ALLOWED_HOSTS =
            List.of("github.com", "release-assets.githubusercontent.com");

    private UpdateLimits() {
    }
}
