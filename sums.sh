#!/bin/sh
# Is all that goes into Lumbre in SHA256SUMS, with this content, and is nothing else there? No file more, none less, and no links.
#   sh sums.sh         everything, as build.sh does
#   sh sums.sh vendor  only what we keep from others, as the tests do
#   sh sums.sh new     writes the list anew. Read the diff of the source first
set -eu
cd "$(dirname "$0")"
WHERE="src res github play vendor AndroidManifest.xml"
if [ "${1:-}" = new ]; then find $WHERE -type f | LC_ALL=C sort | xargs sha256sum > SHA256SUMS; exit; fi
[ "${1:-}" != vendor ] || WHERE=vendor
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
for w in $WHERE; do grep -E "^[0-9a-f]{64}  $w(/|\$)" SHA256SUMS || true; done > "$T/list"
cut -c67- "$T/list" | LC_ALL=C sort > "$T/wanted"
find $WHERE ! -type d | LC_ALL=C sort > "$T/there"
diff "$T/wanted" "$T/there" >&2 || { echo "the files are not those of SHA256SUMS" >&2; exit 1; }
LINKS=$(find $WHERE ! -type d ! -type f); [ -z "$LINKS" ] || { echo "not an ordinary file: $LINKS" >&2; exit 1; }
[ "$(wc -l < "$T/list")" = "$(wc -l < "$T/there")" ] && [ -s "$T/list" ]
sha256sum --quiet -c "$T/list" >&2
