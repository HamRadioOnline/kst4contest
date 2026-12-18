package kst4contest.service.update;

import kst4contest.utils.VersionUtils;

import java.util.Locale;

/**
 * Decides whether a remote stable release counts as an update for the installed build.
 * The numeric parts are compared first. On equal numbers, only a pre-release
 * (rc, beta, alpha) is upgraded to the final release. Nightly, git and dev builds
 * are never offered the same stable number.
 */
public final class UpdateVersionComparator {

    private UpdateVersionComparator() {
    }

    /**
     * @param remoteStable version announced by the feed
     * @param installed    version of the running build
     * @return true if the remote version is an update; false otherwise, including unparsable input
     */
    public static boolean isNewer(String remoteStable, String installed) {
        if (remoteStable == null || installed == null) {
            return false;
        }
        int comparison;
        try {
            comparison = VersionUtils.compareStableVersions(remoteStable, installed);
        } catch (RuntimeException e) {
            return false;
        }
        if (comparison != 0) {
            return comparison > 0;
        }
        return isPreRelease(installed);
    }

    private static boolean isPreRelease(String version) {
        int hyphen = version.indexOf('-');
        if (hyphen < 0) {
            return false;
        }
        String suffix = version.substring(hyphen + 1).toLowerCase(Locale.ROOT);
        return suffix.startsWith("rc") || suffix.startsWith("beta") || suffix.startsWith("alpha");
    }
}
