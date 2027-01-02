# Called by compare.sh: what the app weighs as it is, and with the ML-KEM of Bouncy Castle in the place of ours. Everything else is the same, and nothing of this is kept.
[ -d build/gen ] || { echo "first: UNSIGNED=1 sh build.sh"; exit 1; }
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
python3 - "$O/src/KemSwapped.kt" <<'P'
import re, sys
s = open('src/app/lumbre/Kem.kt').read()
for name, rest in (('publicKey', 'seed'), ('wrap', 'pub, random32'), ('unwrap', 'seed, cipher'), ('valid', 'pub')): # the four operations go to the other one. The hashes stay: others need them
    s, n = re.subn(r'(    fun ' + name + r'\([^)]*\)[^={]*)(\{\n.*?\n    \}\n|= [^\n]*\n)', lambda m: m[1].rstrip() + ' = KemBouncy.' + name + '(' + rest + ')\n', s, count=1, flags=re.S)
    if n != 1: sys.exit('Kem.kt has changed: ' + name)
open(sys.argv[1], 'w').write(s)
P
weigh() { # name, and the files with the ML-KEM
    N=$1; shift; rm -rf "$O/$N"; mkdir -p "$O/$N/classes" "$O/$N/dex"
    ALL="$(find src github/app -name '*.kt' ! -name Kem.kt) $*"; MORE=$(find src github/app build/gen -name '*.java')
    "$K/bin/kotlinc" -no-jdk -no-reflect -nowarn -jvm-target 1.8 -cp "$LIB:$O/bc" -d "$O/$N/classes" $ALL $MORE
    javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$LIB:$BT/core-lambda-stubs.jar" -cp "$O/$N/classes:$O/bc:$K/lib/kotlin-stdlib.jar" -d "$O/$N/classes" $MORE $(echo "$*" | tr ' ' '\n' | grep '\.java$' || true)
    (cd "$O/$N/classes" && zip -qrX ../in.jar .); (cd "$O/bc" && zip -qrX "$O/$N/bc.jar" .)
    { cat keep.pro; echo "-dontwarn org.bouncycastle.**"; echo "-dontwarn javax.**"; } > "$O/$N/rules.pro"
    java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$LIB" --pg-conf "$O/$N/rules.pro" --pg-map-output "$O/$N/map.txt" --output "$O/$N/dex" "$K/lib/kotlin-stdlib.jar" "$O/$N/in.jar" "$O/$N/bc.jar" > "$O/$N/log" 2>&1 || { tail -20 "$O/$N/log"; exit 1; }
    (cd "$O/$N/dex" && zip -qX9 ../code.zip classes*.dex)
    echo "$N: $(cat "$O/$N"/dex/classes*.dex | wc -c) bytes of code, $(wc -c < "$O/$N/code.zip") compressed, $(grep -c '^org\.bouncycastle' "$O/$N/map.txt" || true) classes of Bouncy Castle"
}
weigh with-ours src/app/lumbre/Kem.kt
weigh with-theirs "$O/src/KemSwapped.kt" "$L/KemBouncy.java"
echo "what Bouncy Castle has more with its ML-KEM:"
for N in with-ours with-theirs; do grep '^org\.bouncycastle' "$O/$N/map.txt" | sed 's/ ->.*//' | sort > "$O/$N/names"; done
comm -13 "$O/with-ours/names" "$O/with-theirs/names" | sed 's/^/  /'
