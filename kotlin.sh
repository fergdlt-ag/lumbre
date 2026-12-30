#!/bin/sh
# Puts the Kotlin compiler into a new folder and prints where it is:   sh kotlin.sh FOLDER
# It comes from the releases of JetBrains: this version, with this content, or nothing. The archive is kept, so it is fetched only once.
# But it is checked and unpacked anew each time: what lay around unpacked, nobody would check.
# To change the version, compare the hash with https://github.com/JetBrains/kotlin/releases and with a second source.
set -eu
V=2.4.21
H=7cc140e76daf416a0424a5557f99afd7ca89ebd463ea1101261e3e01c33e75cd
Z=${KOTLIN_CACHE:-$HOME/.cache/lumbre}/kotlin-compiler-$V.zip
T=${1:?which folder?}
mkdir -p "${Z%/*}"
if [ ! -f "$Z" ]; then
    curl -sSfL --retry 3 --proto '=https' --proto-redir '=https' -o "$Z.$$" "https://github.com/JetBrains/kotlin/releases/download/v$V/kotlin-compiler-$V.zip" >&2
    mv "$Z.$$" "$Z"
fi
rm -rf "$T"; mkdir -p "$T"
cp "$Z" "$T/zip" # what is checked is what is unpacked
echo "$H  $T/zip" | sha256sum --quiet -c - >&2 || { rm -rf "$Z" "$T"; echo "this is not the compiler that we know" >&2; exit 1; }
unzip -q "$T/zip" -d "$T"; rm "$T/zip"
echo "$T/kotlinc"
