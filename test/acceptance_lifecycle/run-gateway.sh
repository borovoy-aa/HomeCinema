#!/usr/bin/env bash
# Invoke from isolated CI after Android build + tools/protocol-test.sh (real classes).
set -euo pipefail
cd "$(dirname "$0")/../.."
d=build/java-test
j=build/intermediates/javac/release/compileReleaseJavaWithJavac/classes
sdk="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
cp="$d:android/app/$j:tv/$j:$d/json.jar:$d/nano.jar:android/binaries/bcprov-jdk15to18-1.81.jar:$sdk"
mkdir -p build/acceptance-lifecycle
javac -cp "$cp" -d "$d" test/Protocol.java test/acceptance_lifecycle/HubMetadataRecovery.java
case "${1:-}" in
  --red)
    # Capture actual JVM result, validate exactly one known assertion and five controls.
    out=build/acceptance-red
    mkdir -p "$out"
    rc=0
    java -ea -cp "$cp" dev.hck.homecinema.HubMetadataRecovery >"$out/hub-stdout.txt" 2>"$out/hub-stderr.txt" || rc=$?
    cat "$out/hub-stdout.txt" "$out/hub-stderr.txt"
    python3 test/acceptance_lifecycle/verify-red.py "$out/hub-stdout.txt" "$out/hub-stderr.txt" "$rc"
    ;;
  "") java -ea -cp "$cp" dev.hck.homecinema.HubMetadataRecovery ;;
  *) echo "Unknown mode" >&2; exit 2 ;;
esac
