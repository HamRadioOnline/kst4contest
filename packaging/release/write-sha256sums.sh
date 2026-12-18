#!/usr/bin/env bash
#
# Writes the checksum list of a release (spec 1c).
#
#   write-sha256sums.sh <dir> <out>
#
# One line "<sha256>  <file name>" per regular file below <dir>, in any depth. Only
# the file name is written, not the path under <dir>, because the client looks a
# download up by the name it has in the release. Lines are sorted by file name
# (byte order). Two files with the same name would make that lookup ambiguous, so
# the script fails on a duplicate name and writes nothing. It also fails on an empty
# <dir> and on names containing whitespace or a backslash, which sha256sum-style
# lists cannot carry unescaped.
set -euo pipefail
export LC_ALL=C

fail() {
    echo "write-sha256sums.sh: $*" >&2
    exit 1
}

[[ $# -eq 2 ]] || fail "usage: write-sha256sums.sh <dir> <out>"
DIR="$1"
OUT="$2"
[[ -d $DIR ]] || fail "not a directory: $DIR"

if command -v sha256sum >/dev/null 2>&1; then
    hash_file() { sha256sum -b -- "$1" | cut -d' ' -f1; }
elif command -v shasum >/dev/null 2>&1; then
    hash_file() { shasum -a 256 -b -- "$1" | cut -d' ' -f1; }
else
    fail "neither sha256sum nor shasum is available"
fi

LIST="$(mktemp)"
trap 'rm -f -- "$LIST"' EXIT

# name<TAB>path, so sorting by name keeps each path next to its name.
count=0
while IFS= read -r -d '' path; do
    name="${path##*/}"
    if [[ $name =~ [[:space:]\\] ]]; then
        fail "file name contains whitespace or a backslash: $path"
    fi
    printf '%s\t%s\n' "$name" "$path" >> "$LIST"
    count=$((count + 1))
done < <(find "$DIR" -type f -print0)

[[ $count -gt 0 ]] || fail "no files below $DIR"

duplicates="$(cut -f1 "$LIST" | sort | uniq -d)"
if [[ -n $duplicates ]]; then
    fail "duplicate file names below $DIR: $(printf '%s' "$duplicates" | tr '\n' ' ')"
fi

# Written next to <out> first, so a failure never leaves a half-written list.
TMP_OUT="$OUT.tmp.$$"
trap 'rm -f -- "$LIST" "$TMP_OUT"' EXIT
sort -t "$(printf '\t')" -k1,1 "$LIST" | while IFS="$(printf '\t')" read -r name path; do
    hash="$(hash_file "$path")" || exit 1
    [[ $hash =~ ^[0-9a-f]{64}$ ]] || exit 1
    printf '%s  %s\n' "$hash" "$name"
done > "$TMP_OUT"
mv -f -- "$TMP_OUT" "$OUT"
