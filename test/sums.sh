#!/bin/sh
# Does sums.sh refuse what nobody has looked at? Each time in a copy, and always before anything is compiled.
set -eu
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
afresh() { rm -rf "$T/l"; mkdir "$T/l"; cp -r src res github play vendor AndroidManifest.xml SHA256SUMS sums.sh build.sh test.sh "$T/l/"; }
refuses() { # what was done, and the folder to look at
    for how in "" vendor; do if (cd "$T/l" && sh sums.sh $how) 2> /dev/null; then echo "BAD: $1"; exit 1; fi; done
    for how in build.sh test.sh; do # neither goes on to look for a compiler
        if (cd "$T/l" && PATH="$T/bin:$PATH" ANDROID_HOME="$T/sdk" sh $how) > "$T/out" 2>&1; then echo "BAD: $how, $1"; exit 1; fi
        grep -qE "not those of SHA256SUMS|FAILED|not an ordinary file" "$T/out" || { echo "BAD: $how stops for another reason, $1"; cat "$T/out"; exit 1; }
        if grep -q "a compiler runs" "$T/out"; then echo "BAD: $how compiles, $1"; exit 1; fi
    done
    echo "  ok  refuses $1"
}
mkdir -p "$T/bin" "$T/sdk/build-tools/36.0.0" "$T/sdk/platforms/android-36"
printf '#!/bin/sh\necho "a compiler runs"\nexit 1\n' > "$T/bin/javac"; chmod +x "$T/bin/javac"
afresh; (cd "$T/l" && sh sums.sh && sh sums.sh vendor); echo "  ok  accepts what is there"
V=vendor/bouncycastle/core/src/main/java/org/bouncycastle/util
afresh; echo 'class Extra {}' > "$T/l/vendor/Extra.java"; refuses "one file more, outside their folders"
afresh; echo 'class Extra {}' > "$T/l/$V/Extra.java"; refuses "one file more, among theirs"
afresh; rm "$T/l/$V/Arrays.java"; refuses "one less"
afresh; echo '// more' >> "$T/l/$V/Arrays.java"; refuses "one changed"
afresh; mv "$T/l/$V/Arrays.java" "$T/l/x"; ln -s "$T/l/x" "$T/l/$V/Arrays.java"; refuses "a link to the same content"
afresh; sed -i '/Arrays.java$/d' "$T/l/SHA256SUMS"; refuses "one that the list does not name"
