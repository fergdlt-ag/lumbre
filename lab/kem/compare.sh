#!/bin/sh
# Our ML-KEM-1024 and that of Bouncy Castle, side by side. Nothing of this goes into the app. Needs a JDK with ML-KEM (25), git, python3 and the internet.
#   sh lab/kem/compare.sh         does each of them do what NIST and Wycheproof have published, and do they understand each other? Yes or no
#   sh lab/kem/compare.sh speed   how long each takes on this computer. That is never a yes or no
#   sh lab/kem/compare.sh size    what each weighs after R8. Needs ANDROID_HOME and a build (UNSIGNED=1 sh build.sh)
# On a phone: see phone.sh
set -eu
cd "$(dirname "$0")/../.."
L=$PWD/lab/kem; O=$PWD/build/kem; WHAT=${1:-conform}
NIST=3adf0837732eab0f801b387692b2db2166687208; WYCHE=cb2308fa39a7451e03405ef4796d62dc9924d82d # the versions of the examples
rm -rf "$O"; mkdir -p "$O/theirs" "$O/nist" "$O/wyche" "$O/bc" "$O/src" "$O/out"
at() { # folder, address, commit, and the only paths that we want
    git -C "$1" init -q; git -C "$1" remote add origin "$2"; git -C "$1" config remote.origin.promisor true; git -C "$1" config remote.origin.partialclonefilter blob:none
    git -C "$1" fetch -q --depth 1 --filter=blob:none origin "$3"
    d=$1; c=$3; shift 3; git -C "$d" sparse-checkout set --no-cone "$@"; git -C "$d" checkout -q "$c"
    [ "$(git -C "$d" rev-parse HEAD)" = "$c" ]
}
at "$O/theirs" https://github.com/bcgit/bc-java "$(cut -d' ' -f1 vendor/bouncycastle/COMMIT)" '/core/src/main/java/' '/LICENSE.md'
(cd "$O/theirs" && sha256sum --quiet -c "$L/FILES")
if [ "$WHAT" = conform ]; then
    at "$O/nist" https://github.com/usnistgov/ACVP-Server $NIST '/gen-val/json-files/ML-KEM-*'
    at "$O/wyche" https://github.com/C2SP/wycheproof $WYCHE '/testvectors_v1/mlkem_1024_*'
    (cd "$O" && sha256sum --quiet -c "$L/VECTORS")
    python3 "$L/vectors.py" "$O/nist" "$O/wyche" > "$O/vectors.txt"
    echo "$(wc -l < "$O/vectors.txt") published examples for ML-KEM-1024"
fi
sh sums.sh vendor
K=$(sh kotlin.sh "$O/kotlin")
# Theirs: what the app has already, and the files of our list. Not one more: it would not compile
javac --release 8 -encoding UTF-8 -nowarn -Xlint:-options -d "$O/bc" $(find vendor/bouncycastle/*/src/main/java -name '*.java') $(cut -c67- "$L/FILES" | sed "s|^|$O/theirs/|")
# Ours as they are, and once more with the other ML-KEM in its place, as a version of Lumbre that had changed
for f in CallKeys Peers; do
    sed -E "s/^class $f\(/class ${f}Bouncy(/; s/\bPlatform\b/PlatformBouncy/g; s/\bKem\.(publicKey|wrap|unwrap|valid)\b/KemBouncy.\1/g" src/app/lumbre/$f.kt > "$O/src/${f}Bouncy.kt"
    [ "$(grep -c KemBouncy "$O/src/${f}Bouncy.kt")" -ge 3 ]
done
CORE=$(sed -n 's/^SRC="$(for f in \(.*\); do echo.*/\1/p' test.sh | tr ' ' '\n' | sed 's|.*|src/app/lumbre/&.kt|')
JAVA="$L/KemBouncy.java $L/Conform.java $L/Speed.java $(echo test/core/*.java)"
"$K/bin/kotlinc" -no-reflect -nowarn -jvm-target 1.8 -cp "$O/bc" -d "$O/out" $CORE "$O"/src/*.kt $JAVA
CP="$O/out:$O/bc:$K/lib/kotlin-stdlib.jar"
javac -encoding UTF-8 -nowarn -Xlint:-classfile -cp "$CP" -d "$O/out" $JAVA
case $WHAT in
    conform) java -ea -cp "$CP" app.lumbre.Conform "$O/vectors.txt";;
    speed) java -version 2>&1 | grep -i runtime; echo "$(uname -m), $(nproc) processors"
        for what in key wrap open call; do for who in ours theirs; do java -cp "$CP" app.lumbre.Speed $who $what; done; done;;
    size) . "$L/size.sh";;
    phone) ;; # phone.sh goes on from here
    *) echo "conform, speed or size?"; exit 1;;
esac
