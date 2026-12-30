#!/bin/sh
# Which tests can this change make fail? sh test/what.sh COMMIT compares with that commit. Without one: all of them.
# It does not guess what belongs together. The decisions are tested without Android, with the files that test.sh names and no others,
# so a screen cannot break them. The phone tests use the whole app: only words for people cannot break those. Whatever is not known here runs everything.
set -eu
cd "$(dirname "$0")/.."
core=false phone=false
all() { echo "core=true"; echo "phone=true"; exit 0; }
[ -n "${1:-}" ] || all
O=$(mktemp); trap 'rm -f "$O"' EXIT
git diff --name-only --no-renames "$1" HEAD > "$O" || all
[ -s "$O" ] || all
CORE=" $(sed -n 's/.*for f in \(.*\); do echo.*/\1/p' test.sh) "
[ ${#CORE} -gt 100 ] || all
while read -r f; do
    case $f in
        test/FEATURES.md|test/device/*) phone=true;;
        test.sh|test/core/*|test/mutants.py) core=true;;
        src/app/lumbre/*.java|src/app/lumbre/*.kt)
            phone=true; n=${f##*/}
            case $CORE in *" ${n%.*} "*) core=true;; esac;;
        res/*|github/*|play/*|AndroidManifest.xml|SHA256SUMS) phone=true;;
        *.md) ;;
        *) core=true phone=true;;
    esac
done < "$O"
echo "core=$core"; echo "phone=$phone"
