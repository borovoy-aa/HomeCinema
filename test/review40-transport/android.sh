#!/usr/bin/env bash
# Run only inside the isolated, booted CI AVD (not against an attached user device).
set -euo pipefail
mode=${1:?expected baseline or candidate}
[[ "$mode" == baseline || "$mode" == candidate ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 || "$(adb shell getprop ro.boot.qemu | tr -d '\r')" == 1 ]]
root=$(cd "$(dirname "$0")/../.." && pwd)
src="$root/android/app/src/main/java/dev/hck/homecinema"
sdk="${ANDROID_HOME:?}/platforms/android-35/android.jar"
d8="$ANDROID_HOME/build-tools/35.0.0/d8"
out="$root/build/tv-hub-emulator/transport-$mode"
mkdir -p "$out"
tmp=$(mktemp -d)
peer="/data/local/tmp/node01-transport-${RANDOM}-$$.jar"
cleanup() { adb shell rm -f "$peer" >/dev/null 2>&1 || :; rm -rf "$tmp"; }
trap cleanup EXIT
mkdir "$tmp/classes"
javac --release 11 -cp "$sdk" -d "$tmp/classes" \
    "$src"/{ParserSearch,SearchResults,TorrentMagnet,NativeTorrent,PhoneCandidateFormat}.java \
    "$root/shared/src/main/java/dev/hck/diag/ReadBudget.java" \
    "$root/test/review40-transport/AndroidTransportFixture.java"
jar cf "$tmp/input.jar" -C "$tmp/classes" .
"$d8" --min-api 26 --lib "$sdk" --output "$tmp/fixture.jar" "$tmp/input.jar"
adb push "$tmp/fixture.jar" "$peer" >/dev/null
adb shell chmod 444 "$peer"
for pass in 1 2 3; do
    timeout 90 adb shell "CLASSPATH=$peer app_process /system/bin dev.hck.homecinema.AndroidTransportFixture $mode" \
        | tr -d '\r' | tee "$out/pass-$pass.log"
    grep -Fxq "ANDROID_TRANSPORT_PASS $mode" "$out/pass-$pass.log"
done
