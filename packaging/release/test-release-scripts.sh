#!/usr/bin/env bash
#
# Tests write-sha256sums.sh and sign-ed25519.sh with the public TEST key pair from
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
