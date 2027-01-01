#!/usr/bin/env bash
# Called after tools/build.sh and tools/protocol-test.sh; indices are fixture-only.
set -euo pipefail
cd "$(dirname "$0")/../.."
d=build/java-test
j=build/intermediates/javac/release/compileReleaseJavaWithJavac/classes
sdk="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
cp="$d:android/app/$j:tv/$j:$d/json.jar:$d/nano.jar:android/binaries/bcprov-jdk15to18-1.81.jar:$sdk"
out=build/review40-followup
mkdir -p "$out"
javac -cp "$cp" -d "$d" test/review40_followup/{Verify40,TVReason,Boundary}.java
for n in 1 2 3; do
    java -ea -cp "$cp" dev.hck.homecinema.Verify40 > "$out/host$n"
    if [[ "${1:-}" != "--baseline" ]]; then
        java -ea -cp "$cp" dev.hck.homecinema.Boundary > "$out/boundary$n"
        java -ea -cp "$cp" dev.hck.tv.TVReason > "$out/tv-reason$n"
    fi
done
