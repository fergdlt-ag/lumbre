#!/bin/sh
# Fetches the Kotlin compiler, once, from the releases of JetBrains: this version, with this content, or nothing. Prints where it is.
# No Gradle and no plugins. It is the only thing that Lumbre is built with and that does not come with the JDK or the Android SDK.
# To change the version, compare the hash with https://github.com/JetBrains/kotlin/releases and with a second source.
set -eu
V=2.4.21
H=7cc140e76daf416a0424a5557f99afd7ca89ebd463ea1101261e3e01c33e75cd
D=${KOTLIN_CACHE:-$HOME/.cache/lumbre}
Z=$D/kotlin-compiler-$V.zip
mkdir -p "$D"
if [ ! -f "$Z" ]; then
    curl -sSfL --retry 3 --proto '=https' --proto-redir '=https' -o "$Z.part" "https://github.com/JetBrains/kotlin/releases/download/v$V/kotlin-compiler-$V.zip" >&2
    mv "$Z.part" "$Z"
fi
echo "$H  $Z" | sha256sum --quiet -c - >&2 || { rm -f "$Z"; echo "this is not the compiler that we know" >&2; exit 1; }
[ -f "$D/$V/kotlinc/lib/kotlin-compiler.jar" ] || { rm -rf "$D/$V.part" "$D/$V"; mkdir "$D/$V.part"; unzip -q "$Z" -d "$D/$V.part"; mv "$D/$V.part" "$D/$V"; }
echo "$D/$V/kotlinc"
