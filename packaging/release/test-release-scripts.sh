#!/usr/bin/env bash
#
# Tests write-sha256sums.sh, sign-ed25519.sh, gradle-build-values.sh and
# check-release-keys.sh with the public TEST key pairs from
# core/src/test/resources/update/keys (never a release key).
#
#   packaging/release/test-release-scripts.sh            shell checks only
#   RUN_JAVA_TEST=1 packaging/release/test-release-scripts.sh
#                                                        also runs the Java test
#                                                        opensslSignatureVerifies
#
# Ed25519 signatures are deterministic, so signing the test sample with the test key
# must reproduce the committed sample.txt.sig byte for byte. That committed file is
# what the Java test opensslSignatureVerifies reads, so equality here means the Java
# verifier accepts exactly what sign-ed25519.sh writes.
set -euo pipefail
export LC_ALL=C

cd "$(dirname "$0")/../.."
REPO_ROOT="$PWD"
SCRIPTS="$REPO_ROOT/packaging/release"
KEYS="$REPO_ROOT/core/src/test/resources/update/keys"

WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

failures=0
pass() { echo "PASS: $*"; }
fail() { echo "FAIL: $*" >&2; failures=$((failures + 1)); }

sha256_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | cut -d' ' -f1
    else
        shasum -a 256 "$1" | cut -d' ' -f1
    fi
}

# --- write-sha256sums.sh -------------------------------------------------------

mkdir -p "$WORK/assets/windows" "$WORK/assets/linux/nested"
printf 'zip payload\n' > "$WORK/assets/windows/b-app-windows-x64.zip"
printf 'appimage payload\n' > "$WORK/assets/linux/nested/a-app-linux-x86_64.AppImage"

if bash "$SCRIPTS/write-sha256sums.sh" "$WORK/assets" "$WORK/SHA256SUMS.txt"; then
    expected="$(printf '%s  %s\n%s  %s\n' \
        "$(sha256_of "$WORK/assets/linux/nested/a-app-linux-x86_64.AppImage")" a-app-linux-x86_64.AppImage \
        "$(sha256_of "$WORK/assets/windows/b-app-windows-x64.zip")" b-app-windows-x64.zip)"
    if [[ "$(cat "$WORK/SHA256SUMS.txt")" == "$expected" ]]; then
        pass "SHA256SUMS.txt lists basenames, sorted, with their SHA-256"
    else
        fail "SHA256SUMS.txt content differs"
        diff <(printf '%s\n' "$expected") "$WORK/SHA256SUMS.txt" >&2 || true
    fi
else
    fail "write-sha256sums.sh failed on valid input"
fi

mkdir -p "$WORK/dup/a" "$WORK/dup/b"
printf 'one\n' > "$WORK/dup/a/same.txt"
printf 'two\n' > "$WORK/dup/b/same.txt"
if bash "$SCRIPTS/write-sha256sums.sh" "$WORK/dup" "$WORK/dup-sums.txt" 2>/dev/null; then
    fail "write-sha256sums.sh accepted duplicate basenames"
elif [[ -e "$WORK/dup-sums.txt" ]]; then
    fail "write-sha256sums.sh left an output file after refusing duplicates"
else
    pass "duplicate basenames are refused"
fi

mkdir -p "$WORK/empty"
if bash "$SCRIPTS/write-sha256sums.sh" "$WORK/empty" "$WORK/empty-sums.txt" 2>/dev/null; then
    fail "write-sha256sums.sh accepted an empty directory"
else
    pass "an empty directory is refused"
fi

# --- sign-ed25519.sh -----------------------------------------------------------

if ED25519_SIGNING_KEY="" bash "$SCRIPTS/sign-ed25519.sh" "$WORK/SHA256SUMS.txt" 2>/dev/null; then
    fail "sign-ed25519.sh signed with an empty key"
elif [[ -e "$WORK/SHA256SUMS.txt.sig" ]]; then
    fail "sign-ed25519.sh wrote a signature with an empty key"
else
    pass "an empty ED25519_SIGNING_KEY is refused"
fi

if (unset ED25519_SIGNING_KEY; bash "$SCRIPTS/sign-ed25519.sh" "$WORK/SHA256SUMS.txt" 2>/dev/null); then
    fail "sign-ed25519.sh signed without a key"
else
    pass "a missing ED25519_SIGNING_KEY is refused"
fi

ED25519_SIGNING_KEY="$(cat "$KEYS/test-release.key.pem")"
export ED25519_SIGNING_KEY
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/SHA256SUMS.txt"; then
    base64 -d < "$KEYS/test-release.pub.b64" > "$WORK/pub.der" 2>/dev/null \
        || openssl base64 -d -A -in "$KEYS/test-release.pub.b64" -out "$WORK/pub.der"
    openssl pkey -pubin -inform DER -in "$WORK/pub.der" -out "$WORK/pub.pem"
    openssl base64 -d -A -in "$WORK/SHA256SUMS.txt.sig" -out "$WORK/sig.raw"
    if [[ "$(wc -c < "$WORK/sig.raw" | tr -d ' ')" == 64 ]]; then
        pass "signature is 64 raw bytes"
    else
        fail "signature is not 64 raw bytes"
    fi
    if openssl pkeyutl -verify -rawin -pubin -inkey "$WORK/pub.pem" \
        -in "$WORK/SHA256SUMS.txt" -sigfile "$WORK/sig.raw" >/dev/null; then
        pass "openssl verifies SHA256SUMS.txt.sig with the test public key"
    else
        fail "openssl rejects SHA256SUMS.txt.sig"
    fi
    printf 'tampered\n' >> "$WORK/SHA256SUMS.txt"
    if openssl pkeyutl -verify -rawin -pubin -inkey "$WORK/pub.pem" \
        -in "$WORK/SHA256SUMS.txt" -sigfile "$WORK/sig.raw" >/dev/null 2>&1; then
        fail "openssl accepted the signature over a tampered file"
    else
        pass "a tampered file fails verification"
    fi
else
    fail "sign-ed25519.sh failed with the test key"
fi

# The committed sample signature is what the Java test reads.
cp "$KEYS/sample.txt" "$WORK/sample.txt"
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/sample.txt" \
    && cmp -s "$WORK/sample.txt.sig" "$KEYS/sample.txt.sig"; then
    pass "sign-ed25519.sh reproduces sample.txt.sig byte for byte"
else
    fail "sign-ed25519.sh does not reproduce sample.txt.sig"
fi

# A deploy user signing in a tree someone else can write must not follow links (S1).
mkdir -p "$WORK/links"
printf 'protected\n' > "$WORK/links/protected.txt"
cp "$KEYS/sample.txt" "$WORK/links/real.xml"
ln -s "$WORK/links/real.xml" "$WORK/links/linked.xml"
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/links/linked.xml" 2>/dev/null; then
    fail "sign-ed25519.sh signed through a symbolic link"
elif [[ -e "$WORK/links/linked.xml.sig" ]]; then
    fail "sign-ed25519.sh wrote a signature next to a symbolic link"
else
    pass "a symbolic link as the file to sign is refused"
fi
cp "$KEYS/sample.txt" "$WORK/links/feed.xml"
ln -s "$WORK/links/protected.txt" "$WORK/links/feed.xml.sig"
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/links/feed.xml" 2>/dev/null; then
    fail "sign-ed25519.sh signed although the .sig is a symbolic link"
elif [[ "$(cat "$WORK/links/protected.txt")" != protected ]]; then
    fail "sign-ed25519.sh wrote through a symbolic .sig into its target"
else
    pass "a symbolic link as the .sig is refused and its target stays untouched"
fi
mkdir -p "$WORK/links/dir.xml.sig"
cp "$KEYS/sample.txt" "$WORK/links/dir.xml"
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/links/dir.xml" 2>/dev/null; then
    fail "sign-ed25519.sh signed although the .sig is a directory"
else
    pass "a .sig that is no regular file is refused"
fi
cp "$KEYS/sample.txt" "$WORK/links/again.txt"
printf 'stale' > "$WORK/links/again.txt.sig"
if bash "$SCRIPTS/sign-ed25519.sh" "$WORK/links/again.txt" >/dev/null \
    && cmp -s "$WORK/links/again.txt.sig" "$KEYS/sample.txt.sig" \
    && [[ -z "$(find "$WORK/links" -name 'again.txt.sig.*')" ]]; then
    pass "an existing regular .sig is replaced, no temp file stays"
else
    fail "an existing regular .sig was not replaced cleanly"
fi

# --- gradle-build-values.sh ----------------------------------------------------

values="$(APP_VERSION=1.50.0-rc03 UPDATE_REPOSITORY=HamRadioOnline/kst4contest \
    GITHUB_REPOSITORY=HamRadioOnline/kst4contest bash "$SCRIPTS/gradle-build-values.sh" windows-zip)" || values=""
if [[ $values == $'-PpackageType=windows-zip\n-PappVersion=1.50.0-rc03\n-PupdateRepository=HamRadioOnline/kst4contest' ]]; then
    pass "official repository: package type, version and repository only"
else
    fail "official repository build values: $values"
fi

values="$(APP_VERSION=1.50.0-dev UPDATE_REPOSITORY=someone/kst4contest GITHUB_REPOSITORY=someone/kst4contest \
    FORK_UPDATE_FEED_URL="" FORK_UPDATE_RELEASE_KEY=abc FORK_UPDATE_FEED_KEY="" \
    bash "$SCRIPTS/gradle-build-values.sh" linux-deb)" || values=""
if [[ $values == $'-PpackageType=linux-deb\n-PappVersion=1.50.0-dev\n-PupdateRepository=someone/kst4contest\n-PupdateFeedUrl=\n-PupdateReleaseKey=abc\n-PupdateFeedKey=' ]]; then
    pass "fork: feed URL and keys from the fork variables, empty by default"
else
    fail "fork build values: $values"
fi

if APP_VERSION="1.50.0-beta-001" UPDATE_REPOSITORY=a/b bash "$SCRIPTS/gradle-build-values.sh" linux-deb >/dev/null 2>&1; then
    fail "gradle-build-values.sh accepted an invalid APP_VERSION"
else
    pass "an invalid APP_VERSION is refused"
fi

if APP_VERSION=1.50.0 UPDATE_REPOSITORY=a/b bash "$SCRIPTS/gradle-build-values.sh" windows-exe >/dev/null 2>&1; then
    fail "gradle-build-values.sh accepted an unknown package type"
else
    pass "an unknown package type is refused"
fi

# --- check-release-keys.sh -----------------------------------------------------

RELEASE_PUB="$(tr -d '[:space:]' < "$KEYS/test-release.pub.b64")"
FEED_PUB="$(tr -d '[:space:]' < "$KEYS/test-feed.pub.b64")"
RELEASE_PEM="$(cat "$KEYS/test-release.key.pem")"
FEED_PEM="$(cat "$KEYS/test-feed.key.pem")"

# A copy of the two key lines of core/build.gradle.kts with chosen defaults.
gradle_fixture() {
    local file="$WORK/build-$1.gradle.kts"
    {
        printf '    property("updateReleaseKey", value("updateReleaseKey", provider { "%s" }))\n' "$2"
        printf '    property("updateFeedKey", value("updateFeedKey", provider { "%s" }))\n' "$3"
    } > "$file"
    printf '%s' "$file"
}

# check_keys <expect: ok, or a fragment of the expected error> <description> <signing key PEM> <repository> <fork release> <fork feed> [gradle file]
check_keys() {
    local expect="$1" what="$2" pem="$3" repo="$4" fork_release="$5" fork_feed="$6" output status
    shift 6
    status=0
    output="$(unset GITHUB_ACTIONS; ED25519_SIGNING_KEY="$pem" GITHUB_REPOSITORY="$repo" \
        PREVIOUS_UPDATE_RELEASE_KEY="${PREVIOUS_KEY:-}" \
        FORK_UPDATE_RELEASE_KEY="$fork_release" FORK_UPDATE_FEED_KEY="$fork_feed" \
        FORK_UPDATE_FEED_URL="${FORK_FEED_URL:-}" \
        bash "$SCRIPTS/check-release-keys.sh" "$@" 2>&1)" || status=$?
    if [[ $output == *"PRIVATE KEY"* || $output == *"$(sed -n 2p "$KEYS/test-release.key.pem")"* ]]; then
        fail "check-release-keys.sh printed the private key ($what)"
    elif [[ $expect == ok && $status -eq 0 ]] \
        || [[ $expect != ok && $status -ne 0 && $output == *"$expect"* ]]; then
        pass "check-release-keys.sh: $what"
    else
        fail "check-release-keys.sh: $what (exit $status): $output"
    fi
}

official="HamRadioOnline/kst4contest"
check_keys ok "official repository, Gradle default matches the signing key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture match "$RELEASE_PUB" "$FEED_PUB")"
check_keys "not the public half" "official repository, Gradle default is another key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture mismatch "$FEED_PUB" "$FEED_PUB")"
check_keys "not the public half" "official repository, signing key does not match the Gradle default" \
    "$FEED_PEM" "$official" "" "" "$(gradle_fixture match "$RELEASE_PUB" "$FEED_PUB")"
check_keys "no release key" "official repository, empty release key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture norelease "" "$FEED_PUB")"
check_keys "no feed key" "official repository, empty feed key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture nofeed "$RELEASE_PUB" "")"
check_keys "no release key" "official repository, fork variables are ignored" \
    "$RELEASE_PEM" "$official" "$RELEASE_PUB" "$FEED_PUB" "$(gradle_fixture empty "" "")"
# The real file is only read here: the test key never matches its (official or empty)
# default, so the check fails, but after reading the default rather than on the format.
check_keys "Release key the build carries (defaults in core/build.gradle.kts)" \
    "the real core/build.gradle.kts is readable" \
    "$RELEASE_PEM" "$official" "" ""
check_keys ok "fork, variables match the signing key" \
    "$RELEASE_PEM" "someone/kst4contest" "$RELEASE_PUB" "$FEED_PUB" "$(gradle_fixture empty "" "")"
check_keys "not the public half" "fork, release variable is another key" \
    "$RELEASE_PEM" "someone/kst4contest" "$FEED_PUB" "$FEED_PUB" "$(gradle_fixture match "$RELEASE_PUB" "$FEED_PUB")"
check_keys "no release key" "fork, empty release variable" \
    "$RELEASE_PEM" "someone/kst4contest" "" "$FEED_PUB"
FORK_FEED_URL="https://example.org/feed.xml" check_keys "no feed key" "fork with a website feed, empty feed variable" \
    "$RELEASE_PEM" "someone/kst4contest" "$RELEASE_PUB" ""
check_keys ok "fork without a website feed needs no feed key" \
    "$RELEASE_PEM" "someone/kst4contest" "$RELEASE_PUB" ""
# Rotation release N: the build carries the new key (here the feed test key), the
# secret is still the old one, declared as the previous key.
PREVIOUS_KEY="$RELEASE_PUB" check_keys ok "rotation, signed with the declared previous key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture rotation "$FEED_PUB" "$FEED_PUB")"
PREVIOUS_KEY="$FEED_PUB" check_keys "not the public half" "rotation, signing key is neither key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture rotation "$FEED_PUB" "$FEED_PUB")"
PREVIOUS_KEY="$RELEASE_PUB" check_keys "no release key" "rotation does not excuse an empty release key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture norelease "" "$FEED_PUB")"
# Both public keys must parse as Ed25519 public keys, not only be non-empty (H7).
X25519_PUB="$(openssl genpkey -algorithm X25519 2>/dev/null | openssl pkey -pubout -outform DER 2>/dev/null | openssl base64 -A)"
check_keys "feed key" "official repository, feed key is no key at all" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture badfeed "$RELEASE_PUB" "not-a-key")"
check_keys "feed key" "official repository, feed key is Base64 but no key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture shortfeed "$RELEASE_PUB" "AAAA")"
check_keys "feed key" "official repository, feed key is an X25519 key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture x25519feed "$RELEASE_PUB" "$X25519_PUB")"
FORK_FEED_URL="https://example.org/feed.xml" check_keys "feed key" "fork with a website feed, feed variable is no key" \
    "$RELEASE_PEM" "someone/kst4contest" "$RELEASE_PUB" "AAAA"
# openssl ignores bytes after the DER structure, Java's X509EncodedKeySpec does not.
FEED_PUB_TRAILING="$( { printf '%s' "$FEED_PUB" | openssl base64 -d -A; printf '\000'; } | openssl base64 -A)"
RELEASE_PUB_TRAILING="$( { printf '%s' "$RELEASE_PUB" | openssl base64 -d -A; printf 'xx'; } | openssl base64 -A)"
check_keys "feed key" "official repository, feed key with a trailing byte" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture trailingfeed "$RELEASE_PUB" "$FEED_PUB_TRAILING")"
PREVIOUS_KEY="$RELEASE_PUB" check_keys "release key" "rotation, the new release key has trailing bytes" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture trailingrotation "$RELEASE_PUB_TRAILING" "$FEED_PUB")"
PREVIOUS_KEY="$RELEASE_PUB" check_keys "release key" "rotation, the new release key is no key" \
    "$RELEASE_PEM" "$official" "" "" "$(gradle_fixture badrotation "AAAA" "$FEED_PUB")"
check_keys "empty or unset" "empty signing key" \
    "" "$official" "" "" "$(gradle_fixture match "$RELEASE_PUB" "$FEED_PUB")"
check_keys "not a readable private key" "signing key that is no private key" \
    "$RELEASE_PUB" "$official" "" "" "$(gradle_fixture match "$RELEASE_PUB" "$FEED_PUB")"

if [[ "${RUN_JAVA_TEST:-0}" == 1 ]]; then
    if ./gradlew -q :core:test --tests 'kst4contest.service.update.UpdateSignatureVerifierTest.opensslSignatureVerifies' \
        && grep -q 'testcase name="opensslSignatureVerifies()"' \
            core/build/test-results/test/TEST-kst4contest.service.update.UpdateSignatureVerifierTest.xml \
        && ! grep -q '<failure' \
            core/build/test-results/test/TEST-kst4contest.service.update.UpdateSignatureVerifierTest.xml; then
        pass "Java opensslSignatureVerifies accepts the signature format"
    else
        fail "Java opensslSignatureVerifies failed"
    fi
fi

if [[ $failures -ne 0 ]]; then
    echo "$failures check(s) failed" >&2
    exit 1
fi
echo "All release script checks passed"
