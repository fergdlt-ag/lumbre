#!/bin/sh
# What Bouncy Castle would weigh in Lumbre, after R8. Needs a build of Lumbre (UNSIGNED=1 ./build.sh) and ANDROID_HOME. Nothing of this goes into the app.
# Only its source, fetched by the number of the commit: whoever changes one letter changes that number. No compiled packages.
set -eu
cd "$(dirname "$0")/../.."
AT=dd1e61c26066d0793d3f348bf6b4d9b73b701e77 # r1rv87, 12 November 2026
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
L=$PWD/lab/bouncy; O=$PWD/build/lab; K=$PWD/build/kotlin/kotlinc; rm -rf "$O"; mkdir -p "$O/bc" "$O/small" "$O/all" "$O/source"
git -C "$O/source" init -q
git -C "$O/source" fetch -q --depth 1 https://github.com/bcgit/bc-java $AT
git -C "$O/source" checkout -q $AT
[ "$(git -C "$O/source" rev-parse HEAD)" = $AT ] && [ -z "$(git -C "$O/source" status --porcelain)" ]
S=$O/source; WHERE=$S/core/src/main/java:$S/tls/src/main/java:$S/util/src/main/java
echo 'import org.bouncycastle.tls.*; class Root { TlsClientProtocol a; TlsServerProtocol b; AbstractTlsClient c; AbstractTlsServer d; org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto e; org.bouncycastle.tls.crypto.impl.TlsAEADCipher f; BasicTlsPSKExternal g; PskKeyExchangeMode h; AlertDescription i; }' > "$O/Root.java"
javac --release 8 -nowarn -Xlint:-options -encoding UTF-8 -d "$O/bc" -sourcepath "$WHERE" "$O/Root.java" 2>&1 | grep -v "^Note" || true
CP=$O/bc:$PWD/build/classes:$LIB
"$K/bin/kotlinc" -no-jdk -no-reflect -jvm-target 1.8 -cp "$CP" -d "$O/small" "$L/Session.kt" "$L/Platform.kt" "$L/Main.kt" "$L/NoTheirs.kt"
"$K/bin/kotlinc" -no-jdk -no-reflect -jvm-target 1.8 -cp "$CP" -d "$O/all" "$L/Session.kt" "$L/Platform.kt" "$L/Bouncy.kt" "$L/Main.kt" "$L/Theirs.kt"
shrink() { # name, rules, folders with classes
    N=$1; R=$2; shift 2; mkdir -p "$O/$N"
    { cat keep.pro; echo "$R"; echo "-dontwarn org.bouncycastle.**"; echo "-dontwarn javax.**"; echo "-printusage $O/$N/gone.txt"; } > "$O/$N.pro"
    J=; for D in "$@"; do F="$O/$N/in$(echo "$D" | tr -c 'a-z\n' _).jar"; (cd "$D" && zip -qrX "$F" . -i '*.class'); J="$J $F"; done
    java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$LIB" --pg-conf "$O/$N.pro" --pg-map-output "$O/$N/map.txt" --output "$O/$N" "$K/lib/kotlin-stdlib.jar" $J > "$O/$N/log" 2>&1 || { tail -30 "$O/$N/log"; exit 1; }
    (cd "$O/$N" && zip -qX9 code.zip classes*.dex)
    echo "$N: $(cat "$O/$N"/classes*.dex | wc -c) bytes of code, $(wc -c < "$O/$N/code.zip") compressed, $(grep -c '^org\.bouncycastle' "$O/$N/map.txt" || true) classes of Bouncy Castle"
}
shrink lumbre "" "$PWD/build/classes"
SESSION='-keep class lab.Session { public *; }'
shrink protocol-only "$SESSION
-keep class lab.Platform { <init>(...); }" "$PWD/build/classes" "$O/small" "$O/bc"
shrink everything "$SESSION
-keep class lab.Bouncy { *; }" "$PWD/build/classes" "$O/all" "$O/bc"
grep '^org\.bouncycastle' "$O/protocol-only/map.txt" | sed 's/ ->.*//; s/\$.*//' | sort -u > "$O/files.txt"
echo "protocol-only needs $(wc -l < "$O/files.txt") source files:"; sed 's/\.[A-Z].*//' "$O/files.txt" | sort | uniq -c
# to try it on a phone, without Lumbre
mkdir -p "$O/try"; { echo '-keep class lab.Main { *; }'; echo '-keep class app.lumbre.Kem { *; }'; echo '-dontwarn **'; } > "$O/try.pro"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$LIB" --pg-conf "$O/try.pro" --output "$O/try" "$K/lib/kotlin-stdlib.jar" "$O/everything"/in*.jar > "$O/try/log" 2>&1 || { tail -30 "$O/try/log"; exit 1; }
(cd "$O/try" && zip -qX9 ../try.jar classes*.dex)
python3 "$L/watch.py" "$O/files.txt" 1.87 $AT "$O/source"
echo "--- and the same with an old version, to see that it notices"
python3 "$L/watch.py" "$O/files.txt" 1.84 d716d7716a452bad283323aefd88ff21eba8deef || true
