#!/bin/sh
# Is what we keep from others exactly what they published? Fetches the commit that we name, and compares every file. Needs git and the internet.
set -eu
cd "$(dirname "$0")/bouncycastle"
AT=$(cut -d' ' -f1 COMMIT)
T=${1:-$(mktemp -d)}; [ -n "${1:-}" ] || trap 'rm -rf "$T"' EXIT
git -C "$T" init -q
git -C "$T" fetch -q --depth 1 https://github.com/bcgit/bc-java "$AT" # git itself checks that the content belongs to this number
git -C "$T" checkout -q FETCH_HEAD
[ "$(git -C "$T" rev-parse HEAD)" = "$AT" ]
n=0
[ "$(find lumbre -type f)" = lumbre/src/main/java/org/bouncycastle/crypto/CryptoServicesRegistrar.java ] # the only one that is ours, see README.md
for f in $(find core tls util -name '*.java' | sort) LICENSE.md; do
    cmp "$f" "$T/$f" || { echo "not theirs: $f"; exit 1; }
    n=$((n + 1))
done
[ $n -gt 100 ] && echo "$n files, all of them as in $(cat COMMIT)"
