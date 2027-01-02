#!/bin/sh
# The same on the phone or emulator that adb sees, without touching the Lumbre that is on it. Needs ANDROID_HOME. What an emulator measures says nothing about a real phone.
set -eu
cd "$(dirname "$0")/../.."
sh lab/kem/compare.sh conform > /dev/null # also leaves the examples there, once they have been looked at
O=$PWD/build/kem
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
K=$(ls -d "$O"/kotlin/kotlinc); D=$O/phone; rm -rf "$D"; mkdir -p "$D"
(cd "$O/out" && zip -qrX "$D/in.jar" . -i '*.class'); (cd "$O/bc" && zip -qrX "$D/bc.jar" . -i '*.class')
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$LIB" --output "$D" "$D/in.jar" "$D/bc.jar" "$K/lib/kotlin-stdlib.jar" > "$D/log" 2>&1 || { tail -20 "$D/log"; exit 1; }
(cd "$D" && zip -qX9 kem.zip classes*.dex)
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }
T=/data/local/tmp/kem
adb shell "rm -rf $T; mkdir -p $T"; adb push "$D/kem.zip" "$O/vectors.txt" $T/ > /dev/null
adb shell "getprop ro.product.model; getprop ro.build.version.release"
run() { adb shell "cd $T && CLASSPATH=$T/kem.zip app_process $T $*; echo ended \$?" | tee "$D/said"; grep -q '^ended 0' "$D/said"; }
run app.lumbre.Conform vectors.txt
for what in key wrap open call; do for who in ours theirs; do run app.lumbre.Speed $who $what 300; done; done
adb shell "rm -rf $T"
