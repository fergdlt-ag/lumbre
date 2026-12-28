#!/bin/sh
# Builds Lumbre with a JDK and Google's Android SDK. Nothing is downloaded, no Gradle, no libraries.
#   ANDROID_HOME must point to an SDK with "build-tools" and "platforms;android-36" or newer.
#   ./build.sh       the version of GitHub: Lumbre.apk, app.lumbre. It has the folder github/, with which it updates itself
#   ./build.sh play  the version of Google Play: Lumbre-play.aab to upload, and the same as Lumbre-play.apk to try it. app.lumbre.play
# All the rest, src/ and res/, is the same in both.
set -eu
cd "$(dirname "$0")"
WHO=${1:-github}
case $WHO in
    github) OUT=Lumbre.apk; ID=app.lumbre;;
    play) OUT=Lumbre-play.apk; ID=app.lumbre.play;;
    *) echo "github or play?"; exit 1;;
esac
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
O=build; rm -rf $O; mkdir -p $O/classes $O/gen

echo "1/5 checking the supply chain"
sha256sum --quiet -c SHA256SUMS
if find src res github play AndroidManifest.xml -type f ! -name '*.java' ! -name '*.xml' ! -path res/raw/harica.pem | grep .; then echo "unexpected file"; exit 1; fi
if grep -rhE '^import ' src github play | sed -E 's/^import (static )?//' | grep -vE '^(android|java|javax\.(crypto|net|xml\.parsers)|org\.(json|xml\.sax))\.'; then echo "unexpected import"; exit 1; fi
if grep -rnE 'DexClassLoader|System\.load|Runtime\.getRuntime|ProcessBuilder|WebView|java\.lang\.reflect' src github play; then echo "unexpected ability"; exit 1; fi
if grep -rl 'URLConnection' src github play | grep -v '^src/app/lumbre/Download.java$'; then echo "only Download may fetch"; exit 1; fi
if grep -rlE 'PackageInstaller|canRequestPackageInstalls|api\.github\.com' src play; then echo "only github/ may update Lumbre"; exit 1; fi
grep -v "$([ $WHO = play ] && echo REQUEST_INSTALL_PACKAGES || echo '^$')" AndroidManifest.xml > $O/AndroidManifest.xml

echo "2/5 resources"
"$BT/aapt2" compile --dir res -o $O/res.zip
"$BT/aapt2" compile --dir $WHO/res -o $O/own.zip
link() {
    "$BT/aapt2" link -I "$LIB" --manifest $O/AndroidManifest.xml --rename-manifest-package $ID \
        --replace-version --version-code "${VERSION:-1}" --version-name "1.${VERSION:-0}" "$@" $O/res.zip $O/own.zip
}
link --java $O/gen -o $O/raw.apk

echo "3/5 code"
javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$LIB:$BT/core-lambda-stubs.jar" \
    -d $O/classes $(find src $WHO/app $O/gen -name '*.java')
find $O/classes -name '*.class' -print0 | sort -z | xargs -0 "$BT/d8" --release --min-api 26 --lib "$LIB" --output $O
touch -t 202601010000 $O/classes.dex            # same source, same bytes
(cd $O && zip -qX raw.apk classes.dex)
"$BT/zipalign" -f 4 $O/raw.apk $O/unsigned.apk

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
echo "unsigned (same for everyone with the same SDK): $(sha256sum < $O/unsigned.apk)"
echo "$OUT: $(sha256sum < $OUT)"
[ $WHO = play ] || exit 0

# What Google Play takes is a bundle: the same pieces, in other folders and with the resources in another format
if grep -qaE 'PackageInstaller|api\.github\.com' $O/classes.dex; then echo "the version of Google Play must not update itself"; exit 1; fi
B=$O/bundle; mkdir -p $B/base/manifest $B/base/dex
link --proto-format -o $O/proto.apk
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
