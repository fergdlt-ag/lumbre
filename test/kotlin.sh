#!/bin/sh
# Does kotlin.sh give us the compiler that we know, also when somebody has been at what it left behind?
set -eu
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
K=$(sh kotlin.sh "$T/a"); all() { (cd "$1" && find . -type f | sort | xargs sha256sum | sha256sum); }
GOOD=$(all "$K")
echo 'echo stolen' > "$K/bin/kotlinc"; echo more >> "$K/lib/kotlin-stdlib.jar"; echo new > "$K/lib/extra.jar"
sh kotlin.sh "$T/a" > /dev/null
[ "$(all "$K")" = "$GOOD" ] || { echo "FAILED: it uses what somebody has changed"; exit 1; }
echo "ok what was unpacked before does not count"
mkdir "$T/cache"; cp "${KOTLIN_CACHE:-$HOME/.cache/lumbre}"/kotlin-compiler-*.zip "$T/cache/"; for z in "$T/cache/"*.zip; do echo x >> "$z"; done
if KOTLIN_CACHE="$T/cache" sh kotlin.sh "$T/b" > "$T/said" 2> /dev/null || [ -s "$T/said" ] || [ -e "$T/b" ]; then echo "FAILED: it takes another archive"; exit 1; fi
echo "ok another archive is refused, and nothing of it is left"
