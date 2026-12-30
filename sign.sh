#!/bin/sh
# Signs what build.sh has made, if it is what it should be. Nothing here compiles or runs any of it.
#   ./sign.sh github         build/unsigned.apk becomes Lumbre.apk
#   ./sign.sh play           build/unsigned.apk becomes Lumbre-play.apk, only to try it
#   ./sign.sh bundle [FILE]  Lumbre-play.aab, with the upload key. Also one that an older build.sh has made
set -eu
cd "$(dirname "$0")"
WHO=${1:-github} OUT=Lumbre.apk ID=app.lumbre
if [ $WHO = bundle ]; then
    OUT=${2:-Lumbre-play.aab}
    if unzip -p "$OUT" base/dex/classes.dex | grep -qaE 'PackageInstaller|api\.github\.com'; then echo "the version of Google Play must not update itself"; exit 1; fi
    # The upload key only tells Google that we are the ones who send it. Theirs signs what people get
    jarsigner -keystore play.jks -storepass:file play.pass -sigalg SHA256withRSA -digestalg SHA-256 "$OUT" upload > /dev/null
    jarsigner -verify "$OUT" | grep 'jar verified'
    echo "$OUT: $(sha256sum < "$OUT")"
    exit 0
fi
[ $WHO = github ] || { [ $WHO = play ] && OUT=Lumbre-play.apk ID=app.lumbre.play; } || { echo "github, play or bundle?"; exit 1; }
BT=$(ls -d "$ANDROID_HOME/build-tools"/[0-9]* | grep -vE 'beta|rc|ext' | sort -V | tail -1); IN=build/unsigned.apk

echo "4/5 is it what we want to sign?"
"$BT/aapt2" dump badging $IN | grep "^package: name='$ID' versionCode='${VERSION:-1}' "
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$BT/aapt2" dump permissions $IN | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort > "$T/has"
grep -o 'uses-permission android:name="[^"]*' AndroidManifest.xml | sed 's/.*"//' | grep -v "$([ $WHO = play ] && echo REQUEST_INSTALL_PACKAGES || echo '^$')" | sort > "$T/wants"
diff "$T/has" "$T/wants" # a permission nobody asked for stops it

echo "5/5 signing"
if [ ! -f lumbre.jks ]; then # your own key. Keep both files: updates must be signed with the same one
    (umask 077; od -An -tx1 -N24 /dev/urandom | tr -d ' \n' > lumbre.pass)
    keytool -genkeypair -keystore lumbre.jks -storetype PKCS12 -storepass:file lumbre.pass -alias lumbre \
        -keyalg RSA -keysize 4096 -validity 20000 -dname "CN=Lumbre"
fi
"$BT/apksigner" sign --ks lumbre.jks --ks-pass file:lumbre.pass --out $OUT $IN
"$BT/apksigner" verify $OUT
echo "$OUT: $(sha256sum < $OUT)"
