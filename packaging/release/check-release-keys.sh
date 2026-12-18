#!/usr/bin/env bash
#
# Checks before a stable release that the build will carry the public keys the
# release needs (#61, spec 1b and 1c):
#
#   ED25519_SIGNING_KEY=<PEM> check-release-keys.sh [gradle-build-file]
#
# The effective keys follow the fork rule of gradle-build-values.sh: in
# HamRadioOnline/kst4contest (or without GITHUB_REPOSITORY) they are the defaults of
# updateReleaseKey and updateFeedKey in core/build.gradle.kts, in any other
# repository the variables FORK_UPDATE_RELEASE_KEY and FORK_UPDATE_FEED_KEY.
#
# Fails when
#   - ED25519_SIGNING_KEY is empty or not an Ed25519 private key,
#   - the effective release key is empty, is no Ed25519 public key, or is not the
#     public half of ED25519_SIGNING_KEY (clients could never verify SHA256SUMS.txt),
#   - the effective feed key is set but is no Ed25519 public key (Base64 of exactly the
#     44-byte X.509 SubjectPublicKeyInfo, the form BuildInfo reads; clients would ignore
#     it; trailing bytes count as wrong, because Java rejects them),
#   - the effective feed key is empty while the build has a website feed (clients
#     would not ask it). The official build always has one; a fork without
#     FORK_UPDATE_FEED_URL uses the GitHub fallback feed only and needs no feed key.
#
# Key rotation (docs/RELEASE_SIGNING.md, section 6): release N carries the new public
# key but is still signed with the old private key, so installed clients can load it.
# For that one release, PREVIOUS_UPDATE_RELEASE_KEY holds the old public key; the
# check then also accepts a signing key whose public half is that old key, with a
# warning. Empty or unset otherwise.
#
# The private key comes from the environment only and is written to a private
# temporary file for openssl, removed on exit. Only public keys are printed.
set -euo pipefail
umask 077
export LC_ALL=C

OFFICIAL_REPOSITORY="HamRadioOnline/kst4contest"

fail() {
    if [[ ${GITHUB_ACTIONS:-} == true ]]; then
        echo "::error::check-release-keys.sh: $*"
    else
        echo "check-release-keys.sh: $*" >&2
    fi
    exit 1
}

[[ $# -le 1 ]] || fail "usage: ED25519_SIGNING_KEY=<PEM> check-release-keys.sh [gradle-build-file]"
GRADLE_FILE="${1:-core/build.gradle.kts}"
[[ -n ${ED25519_SIGNING_KEY:-} ]] || fail "the release signing key is empty or unset"
command -v openssl >/dev/null 2>&1 || fail "openssl is not available"

# The default of one key in core/build.gradle.kts, from the single line
#   property("<name>", value("<name>", provider { "<default>" }))
# Stored in GRADLE_DEFAULT; not a command substitution, so fail() ends the script.
gradle_default() {
    local name="$1" prefix
    prefix="property(\"$name\", value(\"$name\", provider { \""
    [[ -f $GRADLE_FILE ]] || fail "not a file: $GRADLE_FILE"
    [[ $(grep -cF "property(\"$name\"" "$GRADLE_FILE") == 1 \
        && $(grep -cF "$prefix" "$GRADLE_FILE") == 1 ]] \
        || fail "cannot read the default of $name from $GRADLE_FILE"
    GRADLE_DEFAULT="$(sed -n "s/^.*property(\"$name\", value(\"$name\", provider { \"\([^\"]*\)\" })).*\$/\1/p" "$GRADLE_FILE")"
}

if [[ -n ${GITHUB_REPOSITORY:-} && $GITHUB_REPOSITORY != "$OFFICIAL_REPOSITORY" ]]; then
    origin="repository variables of $GITHUB_REPOSITORY"
    release_key="${FORK_UPDATE_RELEASE_KEY:-}"
    feed_key="${FORK_UPDATE_FEED_KEY:-}"
    feed_url="${FORK_UPDATE_FEED_URL:-}"
else
    origin="defaults in $GRADLE_FILE"
    gradle_default updateReleaseKey
    release_key="$GRADLE_DEFAULT"
    gradle_default updateFeedKey
    feed_key="$GRADLE_DEFAULT"
    feed_url="official"
fi

WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

printf '%s\n' "$ED25519_SIGNING_KEY" > "$WORK/key.pem"
key_type="$(openssl pkey -in "$WORK/key.pem" -noout -text 2>/dev/null | head -n 1)" \
    || fail "the release signing key is not a readable private key"
[[ $key_type == ED25519* ]] || fail "the release signing key is not an Ed25519 key"
openssl pkey -in "$WORK/key.pem" -pubout -outform DER -out "$WORK/pub.der" 2>/dev/null \
    || fail "cannot derive the public key from the release signing key"
derived="$(openssl base64 -A -in "$WORK/pub.der")"

# Fails unless $2 is Base64 of exactly a DER Ed25519 public key (X.509
# SubjectPublicKeyInfo, 44 bytes). openssl ignores bytes after the DER structure,
# Java's X509EncodedKeySpec does not, so the decoded bytes must equal openssl's
# own re-encoding of the key.
check_public_key() {
    local what="$1" value="$2" type
    printf '%s' "$value" | openssl base64 -d -A -out "$WORK/check.der" 2>/dev/null \
        || fail "the $what ($origin) is not an Ed25519 public key"
    type="$(openssl pkey -pubin -inform DER -in "$WORK/check.der" -noout -text 2>/dev/null | head -n 1)" \
        || fail "the $what ($origin) is not an Ed25519 public key"
    [[ $type == ED25519* ]] || fail "the $what ($origin) is not an Ed25519 public key"
    openssl pkey -pubin -inform DER -in "$WORK/check.der" -outform DER -out "$WORK/check.reencoded.der" 2>/dev/null \
        || fail "the $what ($origin) is not an Ed25519 public key"
    if [[ "$(wc -c < "$WORK/check.der" | tr -d ' ')" != 44 ]] \
        || ! cmp -s "$WORK/check.der" "$WORK/check.reencoded.der"; then
        fail "the $what ($origin) is not an Ed25519 public key in exact DER form (extra or missing bytes)"
    fi
}

echo "Public key of the release signing key: $derived"
echo "Release key the build carries ($origin): ${release_key:-<empty>}"
echo "Feed key the build carries ($origin): ${feed_key:-<empty>}"

[[ -n $release_key ]] \
    || fail "the build carries no release key ($origin); clients could not verify SHA256SUMS.txt"
check_public_key "release key the build carries" "$release_key"
if [[ -n $feed_key ]]; then
    check_public_key "feed key the build carries" "$feed_key"
fi
previous_key="${PREVIOUS_UPDATE_RELEASE_KEY:-}"
if [[ $release_key != "$derived" ]]; then
    [[ -n $previous_key && $previous_key == "$derived" ]] \
        || fail "the release key the build carries ($origin) is not the public half of the release signing key"
    if [[ ${GITHUB_ACTIONS:-} == true ]]; then
        echo "::warning::Key rotation release: signed with the previous release key, the build carries the new one"
    else
        echo "Key rotation release: signed with the previous release key, the build carries the new one"
    fi
fi
if [[ -z $feed_url ]]; then
    echo "No website feed configured ($origin); the feed key is not needed"
else
    [[ -n $feed_key ]] \
        || fail "the build carries no feed key ($origin); clients would not check the website feed"
fi
echo "Release and feed keys are in place"
