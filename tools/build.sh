#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export FLUTTER_ROOT="${FLUTTER_ROOT:-$(dirname "$(dirname "$(readlink -f "$(command -v flutter)")")")}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
if [[ -n "${HC_KEYSTORE:-}" ]]; then
    test -f "$HC_KEYSTORE"
    : "${HC_PASSWORD:?Missing signing password}"
else
    echo "Testing build only. This signature cannot update the owner release."
fi
flutter --no-version-check precache --android
flutter --no-version-check pub get
dart analyze lib test
# Replay every Flutter test three times; acceptance snapshots are collected
# during those same complete runs, not a second invocation of the UI suite.
for pass in 1 2 3; do
    if [[ "${NODE01_ACCEPTANCE_UI:-0}" == 1 ]]; then
        acceptance_sha="$(git rev-parse HEAD)"
        test "${GITHUB_SHA:-$acceptance_sha}" = "$acceptance_sha"
        NODE01_UI_OUT="$PWD/build/acceptance-ui/$acceptance_sha/pass-$pass" GITHUB_SHA="$acceptance_sha" \
            flutter --no-version-check test --no-pub -r expanded
    else
        flutter --no-version-check test --no-pub -r expanded
    fi
done
command -v ffmpeg >/dev/null && command -v ffprobe >/dev/null || { echo "FFmpeg and FFprobe are required for silent diagnostic fixture"; exit 1; }
python3 tools/prepare.py
python3 tools/diagnostic_media.py android/binaries/assets/diagnostic-media
bash tools/build-native-metrics.sh
bash tools/build-byedpi.sh
bash tools/build-online-probe.sh
bash tools/lampac-compat.sh --package-only
aarch64-linux-gnu-strip --strip-unneeded android/binaries/native/arm64-v8a/libflutter.so
flutter --no-version-check assemble -dTargetPlatform=android-arm64 -dBuildMode=release \
    -dTargetFile=lib/main.dart -dAndroidArchs=android-arm64 --output=build/pre release_android_application
(cd android && gradle --no-daemon :tv:assembleRelease -x lintVitalRelease)
bash tools/pack.sh
(cd android && gradle --no-daemon :app:assembleRelease -x lintVitalRelease)
bash tools/verify.sh
