#!/bin/sh
# Builds the functional tests of the Lumbre in the folder given, already built itself, and signs them with its key.
set -eu
cd "$1"
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
O=build/device; rm -rf $O; mkdir -p $O/classes
javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$LIB:$BT/core-lambda-stubs.jar" \
    -cp build/classes -d $O/classes test/device/DeviceTest.java test/device/Pal.java test/core/Broker.java
"$BT/aapt2" link -I "$LIB" --manifest test/device/AndroidManifest.xml -o $O/tests.apk
find $O/classes -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api 26 --lib "$LIB" --classpath build/classes --output $O
(cd $O && zip -qX tests.apk classes.dex)
"$BT/zipalign" -f 4 $O/tests.apk $O/aligned.apk
"$BT/apksigner" sign --ks lumbre.jks --ks-pass file:lumbre.pass --out $O/LumbreTests.apk $O/aligned.apk
