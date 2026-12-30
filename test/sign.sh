#!/bin/sh
# Can the version for Google Play be signed, this one and the last that was published, with the sign.sh of today? With a key only for this test.
#   ./build.sh play && test/sign.sh
set -eu
cd "$(dirname "$0")/.."
[ ! -f play.jks ] || { echo "there is a real key here"; exit 1; }
trap 'rm -f play.jks play.pass' EXIT
if sh sign.sh bundle > /dev/null 2>&1; then echo "FAILED: signed without a key"; exit 1; fi
od -An -tx1 -N24 /dev/urandom | tr -d ' \n' > play.pass
keytool -genkeypair -keystore play.jks -storetype PKCS12 -storepass:file play.pass -alias upload -keyalg RSA -keysize 2048 -dname "CN=only for a test"
WE=$(keytool -list -v -keystore play.jks -storepass:file play.pass | grep SHA256:)
LAST=$(git ls-remote --tags "https://github.com/${GITHUB_REPOSITORY:-fergdlt-ag/lumbre}" 'v1.*' | sed 's/.*refs.tags.//' | grep -v '\^' | sort -V | tail -1)
D=build/published; rm -rf $D; git init -q $D
git -C $D fetch -q --depth 1 "https://github.com/${GITHUB_REPOSITORY:-fergdlt-ag/lumbre}" "refs/tags/$LAST"; git -C $D checkout -q FETCH_HEAD
(cd $D && UNSIGNED=1 sh build.sh play > build.log 2>&1) || { cat $D/build.log; exit 1; }
for f in Lumbre-play.aab $D/Lumbre-play.aab; do
    if jarsigner -verify $f | grep -q 'jar verified'; then echo "FAILED: $f was signed before"; exit 1; fi
    sh sign.sh bundle $f
    [ "$(keytool -printcert -jarfile $f | grep SHA256: | head -1 | tr -d ' \t')" = "$(echo "$WE" | tr -d ' \t')" ] || { echo "FAILED: $f has another signature"; exit 1; }
done
echo "ok this version and $LAST, signed with our key"
