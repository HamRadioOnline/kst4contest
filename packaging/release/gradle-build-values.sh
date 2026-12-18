#!/usr/bin/env bash
#
# Prints the Gradle arguments that carry the build values of the in-app update
# (#61, spec 1a and 1b), one argument per line:
#
#   gradle-build-values.sh <packageType>
#
# Environment:
#   APP_VERSION        required; full version with suffix, e.g. 1.50.0-rc03
#   UPDATE_REPOSITORY  required; <owner>/<name> the client downloads from
#   GITHUB_REPOSITORY  set by GitHub Actions; decides the fork rule below
#   FORK_UPDATE_FEED_URL, FORK_UPDATE_RELEASE_KEY, FORK_UPDATE_FEED_KEY
#                      repository variables, read only in a fork
#
# Always printed: -PpackageType, -PappVersion, -PupdateRepository.
#
# Fork rule: in HamRadioOnline/kst4contest the feed URL and the public keys keep
# their defaults from core/build.gradle.kts and are not printed. In any other
# repository the official feed and keys would be wrong, so -PupdateFeedUrl,
# -PupdateReleaseKey and -PupdateFeedKey are printed with the fork's variables,
# empty where a variable is not set (empty feed URL: GitHub only; empty key: that
# path is off).
#
# Callers read the lines into an array (bash: mapfile -t; pwsh: Get-Content), so
# no value may contain whitespace; the script checks that and the formats.
set -euo pipefail
export LC_ALL=C

OFFICIAL_REPOSITORY="HamRadioOnline/kst4contest"

fail() {
    echo "gradle-build-values.sh: $*" >&2
    exit 1
}

[[ $# -eq 1 ]] || fail "usage: gradle-build-values.sh <packageType>"
PACKAGE_TYPE="$1"

case "$PACKAGE_TYPE" in
    windows-zip | windows-msi | macos-dmg | linux-appimage | flatpak | linux-deb | linux-rpm | linux-arch) ;;
    *) fail "unknown packageType: $PACKAGE_TYPE" ;;
esac

APP_VERSION="${APP_VERSION:-}"
UPDATE_REPOSITORY="${UPDATE_REPOSITORY:-}"
[[ $APP_VERSION =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.]+)?$ ]] \
    || fail "APP_VERSION '$APP_VERSION' does not match ^[0-9]+.[0-9]+.[0-9]+(-[A-Za-z0-9.]+)?\$"
[[ $UPDATE_REPOSITORY =~ ^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$ ]] \
    || fail "UPDATE_REPOSITORY '$UPDATE_REPOSITORY' is not <owner>/<name>"

printf '%s\n' "-PpackageType=$PACKAGE_TYPE" "-PappVersion=$APP_VERSION" "-PupdateRepository=$UPDATE_REPOSITORY"

if [[ -n ${GITHUB_REPOSITORY:-} && $GITHUB_REPOSITORY != "$OFFICIAL_REPOSITORY" ]]; then
    feed_url="${FORK_UPDATE_FEED_URL:-}"
    release_key="${FORK_UPDATE_RELEASE_KEY:-}"
    feed_key="${FORK_UPDATE_FEED_KEY:-}"
    for value in "$feed_url" "$release_key" "$feed_key"; do
        [[ ! $value =~ [[:space:]] ]] || fail "a fork update variable contains whitespace"
    done
    [[ -z $feed_url || $feed_url == https://* ]] || fail "FORK_UPDATE_FEED_URL must be empty or https://"
    printf '%s\n' "-PupdateFeedUrl=$feed_url" "-PupdateReleaseKey=$release_key" "-PupdateFeedKey=$feed_key"
fi
