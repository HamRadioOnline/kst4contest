#!/usr/bin/env bash
#
# Signs one file with an Ed25519 private key (spec 1c and 1e).
#
#   ED25519_SIGNING_KEY=<PEM> sign-ed25519.sh <file>
#
# Writes <file>.sig: the raw 64-byte Ed25519 signature over the exact bytes of
# <file>, Base64 encoded on one line without a trailing newline. That is the format
# UpdateSignatureVerifier in core reads. The key comes from the environment only,
# never from an argument (arguments show up in process lists). It is written to a
# private temporary file for openssl and removed on exit. The script refuses to run
# when the variable is empty or unset, and checks its own signature with the public
# half of the key before it keeps the .sig.
#
# Used by the release job for SHA256SUMS.txt and the fallback feed, and by the
# website deploy script for the website feed.
set -euo pipefail
umask 077
export LC_ALL=C

fail() {
    echo "sign-ed25519.sh: $*" >&2
    exit 1
}

[[ $# -eq 1 ]] || fail "usage: ED25519_SIGNING_KEY=<PEM> sign-ed25519.sh <file>"
FILE="$1"
# The signer may run in a directory another user can write (the website build output):
# never follow a link, neither for the file nor for the signature next to it.
[[ ! -L $FILE && -f $FILE ]] || fail "not a regular file (or a symbolic link): $FILE"
if [[ -L "$FILE.sig" ]] || { [[ -e "$FILE.sig" ]] && [[ ! -f "$FILE.sig" ]]; }; then
    fail "$FILE.sig exists and is a symbolic link or no regular file; refusing to write it"
fi
[[ -n ${ED25519_SIGNING_KEY:-} ]] || fail "ED25519_SIGNING_KEY is empty or unset; refusing to sign"
command -v openssl >/dev/null 2>&1 || fail "openssl is not available"

WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

printf '%s\n' "$ED25519_SIGNING_KEY" > "$WORK/key.pem"

key_type="$(openssl pkey -in "$WORK/key.pem" -noout -text 2>/dev/null | head -n 1)" \
    || fail "ED25519_SIGNING_KEY is not a readable private key"
[[ $key_type == ED25519* ]] || fail "ED25519_SIGNING_KEY is not an Ed25519 key"

openssl pkeyutl -sign -rawin -inkey "$WORK/key.pem" -in "$FILE" -out "$WORK/sig.raw" \
    || fail "openssl could not sign $FILE"
[[ "$(wc -c < "$WORK/sig.raw" | tr -d ' ')" == 64 ]] || fail "signature is not 64 bytes"

openssl pkey -in "$WORK/key.pem" -pubout -out "$WORK/pub.pem"
openssl pkeyutl -verify -rawin -pubin -inkey "$WORK/pub.pem" \
    -in "$FILE" -sigfile "$WORK/sig.raw" >/dev/null \
    || fail "the new signature does not verify"

openssl base64 -A -in "$WORK/sig.raw" -out "$WORK/sig.b64"
# Written to a new temp file next to the target, then renamed: mv replaces a link
# that appeared meanwhile instead of writing through it.
umask 022
SIG_TMP="$(mktemp "$FILE.sig.XXXXXX")"
trap 'rm -rf -- "$WORK"; rm -f -- "$SIG_TMP"' EXIT
cat -- "$WORK/sig.b64" > "$SIG_TMP"
chmod 0644 "$SIG_TMP"
mv -f -- "$SIG_TMP" "$FILE.sig"
echo "Signed $FILE -> $FILE.sig"
