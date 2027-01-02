#!/bin/sh
# Builds Lumbre with a JDK, Google's Android SDK and the Kotlin compiler that kotlin.sh fetches and checks. No Gradle, no other libraries.
#   ANDROID_HOME must point to an SDK with "build-tools" and "platforms;android-36" or newer.
#   ./build.sh       the version of GitHub: Lumbre.apk, app.lumbre. It has the folder github/, with which it updates itself
#   ./build.sh play  the version of Google Play: Lumbre-play.aab to upload, and the same as Lumbre-play.apk to try it. app.lumbre.play
# With UNSIGNED=1 it stops before signing. In GitHub, sign.sh does the rest on another machine, where nothing of this has run.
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
sh sums.sh
if find src res github play AndroidManifest.xml -type f ! -name '*.java' ! -name '*.kt' ! -name '*.xml' ! -path res/raw/harica.pem | grep .; then echo "unexpected file"; exit 1; fi
if find vendor -type f ! -name '*.java' ! -path 'vendor/bouncycastle/[A-Z]*' ! -name check.sh ! -name 'watch*.py' | grep .; then echo "unexpected file"; exit 1; fi
if grep -rl 'bouncycastle' src github play | grep -vE '^src/app/lumbre/(CallKeys|Kem).kt$'; then echo "only CallKeys and Kem may use it"; exit 1; fi
if grep -rhE '^import ' src github play | sed -E 's/^import (static )?//' | grep -vE '^(org\.bouncycastle\.(tls|crypto)|android|java|kotlin|javax\.(crypto|net|xml\.parsers)|org\.(json|xml\.sax))\.'; then echo "unexpected import"; exit 1; fi
if grep -rnE 'DexClassLoader|System\.load|Runtime\.getRuntime|ProcessBuilder|WebView|java\.lang\.reflect|kotlin\.(reflect|script)|Class\.forName' src github play vendor --include='*.java' --include='*.kt' | grep -v 'Runtime\.getRuntime()\.maxMemory();$'; then echo "unexpected ability"; exit 1; fi
if grep -rlE 'URLConnection|java\.net\.(URL\b|\*)' src github play vendor --include='*.java' --include='*.kt' | grep -v '^src/app/lumbre/Download.kt$'; then echo "only Download may fetch"; exit 1; fi
if grep -rlE 'PackageInstaller|canRequestPackageInstalls|api\.github\.com' src play; then echo "only github/ may update Lumbre"; exit 1; fi
grep -v "$([ $WHO = play ] && echo REQUEST_INSTALL_PACKAGES || echo '^$')" AndroidManifest.xml > $O/AndroidManifest.xml

K=$(sh kotlin.sh "$PWD/$O/kotlin")
mkdir -p $O/assets/kotlin # parts of its library go into the app, and with them its licence, and those that its README names for that library on Java
(cd "$K/license" && cp LICENSE.txt NOTICE.txt COPYRIGHT.txt third_party/gwt_license.txt third_party/guava_license.txt third_party/threetenbp_license.txt third_party/boost_LICENSE.txt "$OLDPWD/$O/assets/kotlin/")

mkdir $O/assets/bouncycastle; cp vendor/bouncycastle/LICENSE.md $O/assets/bouncycastle/

echo "2/5 resources"
"$BT/aapt2" compile --dir res -o $O/res.zip
"$BT/aapt2" compile --dir $WHO/res -o $O/own.zip
link() {
    "$BT/aapt2" link -I "$LIB" -A $O/assets --manifest $O/AndroidManifest.xml --rename-manifest-package $ID \
        --replace-version --version-code "${VERSION:-1}" --version-name "1.${VERSION:-0}" "$@" $O/res.zip $O/own.zip
}
link --java $O/gen -o $O/raw.apk

echo "3/5 code"
JAVAC="-encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options"
OLD="$LIB:$BT/core-lambda-stubs.jar"
mkdir $O/vendor; javac $JAVAC -bootclasspath "$OLD" -d $O/vendor $(find vendor/bouncycastle/*/src/main/java -name '*.java') # ML-KEM and the protocol of the calls, see vendor/bouncycastle/README.md
SRC=$(find src $WHO/app $O/gen -name '*.java')
"$K/bin/kotlinc" -no-jdk -no-reflect -jvm-target 1.8 -cp "$LIB:$O/vendor" -d $O/classes $(find src $WHO/app -name '*.kt') $SRC
javac $JAVAC -bootclasspath "$OLD" -cp "$O/classes:$O/vendor:$K/lib/kotlin-stdlib.jar" -d $O/classes $SRC
find $O/classes $O/vendor -name '*.class' -print0 | sort -z | xargs -0 java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 \
    --release --min-api 26 --lib "$LIB" --pg-conf keep.pro --output $O "$K/lib/kotlin-stdlib.jar"
[ ! -f $O/classes2.dex ]
touch -t 202601010000 $O/classes.dex            # same source, same bytes
(cd $O && zip -qX raw.apk classes.dex)
"$BT/zipalign" -f 4 $O/raw.apk $O/unsigned.apk
[ "$(unzip -l $O/unsigned.apk "assets/kotlin/*" | grep -c "\.txt$")" = 7 ]
unzip -l $O/unsigned.apk | grep -q "assets/bouncycastle/LICENSE.md"
echo "unsigned (same for everyone with the same SDK): $(sha256sum < $O/unsigned.apk) $(wc -c < $O/classes.dex) bytes of code"
if [ $WHO = play ]; then # what Google Play takes is a bundle: the same pieces, in other folders and with the resources in another format
    B=$O/bundle; mkdir -p $B/base/dex
    link --proto-format -o $O/proto.apk
    (cd $B/base && unzip -q ../../proto.apk && mkdir manifest && mv AndroidManifest.xml manifest/)
    cp $O/classes.dex $B/base/dex/
    printf '\n\010\022\0061.18.1' > $B/BundleConfig.pb # which bundletool this is meant for
    find $B -exec touch -t 202601010000 {} +
    rm -f Lumbre-play.aab; (cd $B && find . -type f | sed 's/^..//' | LC_ALL=C sort | zip -qX ../../Lumbre-play.aab -@)
    [ "$(unzip -l Lumbre-play.aab "base/assets/kotlin/*" | grep -c "\.txt$")" = 7 ]
fi
[ -z "${UNSIGNED:-}" ] || exit 0
sh sign.sh $WHO
if [ $WHO = play ]; then if [ -f play.jks ]; then sh sign.sh bundle; else echo "Lumbre-play.aab: not signed, only to try it"; fi; fi
