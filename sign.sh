#!/bin/sh
# Signs what build.sh has left in build/, and checks it. build.sh calls it by itself, unless it is asked not to.
#   ./sign.sh [github|play]
set -eu
cd "$(dirname "$0")"
WHO=${1:-github}
case $WHO in
    github) OUT=Lumbre.apk;;
    play) OUT=Lumbre-play.apk;;
    *) echo "github or play?"; exit 1;;
esac
BT=$(ls -d "$ANDROID_HOME/build-tools"/[0-9]* | grep -vE 'beta|rc|ext' | sort -V | tail -1); O=build

echo "4/5 signing"
if [ ! -f lumbre.jks ]; then # your own key. Keep both files: updates must be signed with the same one
    (umask 077; od -An -tx1 -N24 /dev/urandom | tr -d ' \n' > lumbre.pass)
    keytool -genkeypair -keystore lumbre.jks -storetype PKCS12 -storepass:file lumbre.pass -alias lumbre \
        -keyalg RSA -keysize 4096 -validity 20000 -dname "CN=Lumbre"
fi
"$BT/apksigner" sign --ks lumbre.jks --ks-pass file:lumbre.pass --out $OUT $O/unsigned.apk

echo "5/5 checking the result"
"$BT/apksigner" verify $OUT
"$BT/aapt2" dump permissions $OUT | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort > $O/has
grep -o 'uses-permission android:name="[^"]*' $O/AndroidManifest.xml | sed 's/.*"//' | sort > $O/wants
diff $O/has $O/wants # a permission nobody asked for stops the build
echo "$OUT: $(sha256sum < $OUT)"
[ $WHO = play ] || exit 0

# What Google Play takes is a bundle: the same pieces, in other folders and with the resources in another format
if grep -qaE 'PackageInstaller|api\.github\.com' $O/classes.dex; then echo "the version of Google Play must not update itself"; exit 1; fi
B=$O/bundle; mkdir -p $B/base/manifest $B/base/dex
(cd $B/base && unzip -q ../../proto.apk && mv AndroidManifest.xml manifest/)
cp $O/classes.dex $B/base/dex/
printf '\n\010\022\0061.18.1' > $B/BundleConfig.pb # which bundletool this is meant for
find $B -exec touch -t 202601010000 {} +
rm -f Lumbre-play.aab; (cd $B && find . -type f | sed 's/^..//' | LC_ALL=C sort | zip -qX ../../Lumbre-play.aab -@)
if [ -f play.jks ]; then # the upload key: it only tells Google that we are the ones who send it. Theirs signs what people get
    jarsigner -keystore play.jks -storepass:file play.pass -sigalg SHA256withRSA -digestalg SHA-256 Lumbre-play.aab upload > /dev/null
    jarsigner -verify Lumbre-play.aab | grep -q 'jar verified'
    echo "Lumbre-play.aab: $(sha256sum < Lumbre-play.aab)"
else echo "Lumbre-play.aab: not signed, only to try it"; fi
