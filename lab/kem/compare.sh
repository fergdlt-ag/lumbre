#!/bin/sh
# The ML-KEM-1024 of Bouncy Castle, which Lumbre uses, and our own of before, side by side. Needs a JDK with ML-KEM (25), git, python3 and the internet.
#   sh lab/kem/compare.sh         does each of them do what NIST and Wycheproof have published, and do they understand each other? Yes or no
#   sh lab/kem/compare.sh speed   how long each takes on this computer. That is never a yes or no
# On a phone: see phone.sh
set -eu
cd "$(dirname "$0")/../.."
L=$PWD/lab/kem; O=$PWD/build/kem; WHAT=${1:-conform}
NIST=3adf0837732eab0f801b387692b2db2166687208; WYCHE=cb2308fa39a7451e03405ef4796d62dc9924d82d # the versions of the examples
rm -rf "$O"; mkdir -p "$O/nist" "$O/wyche" "$O/bc" "$O/src" "$O/out"
at() { # folder, address, commit, and the only paths that we want
    git -C "$1" init -q; git -C "$1" remote add origin "$2"; git -C "$1" config remote.origin.promisor true; git -C "$1" config remote.origin.partialclonefilter blob:none
    git -C "$1" fetch -q --depth 1 --filter=blob:none origin "$3"
    d=$1; c=$3; shift 3; git -C "$d" sparse-checkout set --no-cone "$@"; git -C "$d" checkout -q "$c"
    [ "$(git -C "$d" rev-parse HEAD)" = "$c" ]
}
if [ "$WHAT" = conform ]; then
    at "$O/nist" https://github.com/usnistgov/ACVP-Server $NIST '/gen-val/json-files/ML-KEM-*'
    at "$O/wyche" https://github.com/C2SP/wycheproof $WYCHE '/testvectors_v1/mlkem_1024_*'
    (cd "$O" && sha256sum --quiet -c "$L/VECTORS")
    python3 "$L/vectors.py" "$O/nist" "$O/wyche" > "$O/vectors.txt"
    echo "$(wc -l < "$O/vectors.txt") published examples for ML-KEM-1024"
fi
sh sums.sh vendor
K=$(sh kotlin.sh "$O/kotlin")
javac --release 8 -encoding UTF-8 -nowarn -Xlint:-options -d "$O/bc" $(find vendor/bouncycastle/*/src/main/java -name '*.java')
# Lumbre as it is, and once more with our own ML-KEM in its place, as the versions before had it
for f in CallKeys Peers; do
    sed -E "s/^class $f\(/class ${f}Own(/; s/\bPlatform\b/PlatformOwn/g; s/\bKem\./OwnKem./g" src/app/lumbre/$f.kt > "$O/src/${f}Own.kt"
    [ "$(grep -c OwnKem "$O/src/${f}Own.kt")" -ge 3 ]
done
CORE=$(sed -n 's/^SRC="$(for f in \(.*\); do echo.*/\1/p' test.sh | tr ' ' '\n' | sed 's|.*|src/app/lumbre/&.kt|')
JAVA="$L/Conform.java $L/Speed.java $(echo test/core/*.java)"
"$K/bin/kotlinc" -no-reflect -nowarn -jvm-target 1.8 -cp "$O/bc" -d "$O/out" $CORE $(echo test/core/*.kt) "$O"/src/*.kt $JAVA
CP="$O/out:$O/bc:$K/lib/kotlin-stdlib.jar"
javac -encoding UTF-8 -nowarn -Xlint:-classfile -cp "$CP" -d "$O/out" $JAVA
case $WHAT in
    conform) java -ea -cp "$CP" app.lumbre.Conform "$O/vectors.txt";;
    speed) java -version 2>&1 | grep -i runtime; echo "$(uname -m), $(nproc) processors"
        for what in key wrap open call; do for who in ours theirs; do java -cp "$CP" app.lumbre.Speed $who $what; done; done;;
    *) echo "conform or speed?"; exit 1;;
esac
