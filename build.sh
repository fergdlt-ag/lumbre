#!/bin/sh
# Builds Lumbre.apk with a JDK and Google's Android SDK. Nothing is downloaded, no Gradle, no libraries.
#   ANDROID_HOME must point to an SDK with "build-tools" and "platforms;android-35" or newer.
set -eu
cd "$(dirname "$0")"
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
O=build; rm -rf $O; mkdir -p $O/classes $O/gen

echo "1/5 checking the supply chain"
sha256sum --quiet -c SHA256SUMS
if find src res AndroidManifest.xml -type f ! -name '*.java' ! -name '*.xml' ! -path res/raw/harica.pem | grep .; then echo "unexpected file"; exit 1; fi
if grep -rhE '^import ' src | sed -E 's/^import (static )?//' | grep -vE '^(android|java|javax\.(crypto|net|xml\.parsers)|org\.(json|xml\.sax))\.'; then echo "unexpected import"; exit 1; fi
if grep -rnE 'DexClassLoader|System\.load|Runtime\.getRuntime|ProcessBuilder|WebView|java\.lang\.reflect' src; then echo "unexpected ability"; exit 1; fi
if grep -rlE 'URLConnection|PackageInstaller' src | grep -vE '/(Update|Boot)\.java$'; then echo "only Update may download or install"; exit 1; fi

echo "2/5 resources"
"$BT/aapt2" compile --dir res -o $O/res.zip
"$BT/aapt2" link -I "$LIB" --manifest AndroidManifest.xml \
    --replace-version --version-code "${VERSION:-1}" --version-name "1.${VERSION:-0}" --java $O/gen -o $O/raw.apk $O/res.zip

echo "3/5 code"
javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$LIB:$BT/core-lambda-stubs.jar" \
    -d $O/classes $(find src $O/gen -name '*.java')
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
"$BT/apksigner" sign --ks lumbre.jks --ks-pass file:lumbre.pass --out Lumbre.apk $O/unsigned.apk

echo "5/5 checking the result"
"$BT/apksigner" verify Lumbre.apk
"$BT/aapt2" dump permissions Lumbre.apk | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort > $O/has
grep -o 'uses-permission android:name="[^"]*' AndroidManifest.xml | sed 's/.*"//' | sort > $O/wants
diff $O/has $O/wants # a permission nobody asked for stops the build
echo "unsigned (same for everyone with the same SDK): $(sha256sum < $O/unsigned.apk)"
echo "Lumbre.apk:                                     $(sha256sum < Lumbre.apk)"
