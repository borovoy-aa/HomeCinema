#!/usr/bin/env bash
set -euo pipefail
U=e34c2c25e86955ffb0373f0b60f49b9e2bd7db18; D=${GITHUB_REF_NAME##*-}
[[ "$D" =~ ^[0-9a-f]{40}$ && "$D" != "$U" ]]
git merge-base --is-ancestor "$U" "$D"
case "$GITHUB_REF_NAME" in lab/node01-toolkit-card-smoke-*) phase=smoke;;lab/node01-toolkit-card-full-*) phase=full;; *) exit 2;; esac
export LAB="$RUNNER_TEMP/toolkit-card" OUT="$GITHUB_WORKSPACE/build/toolkit-card"
mkdir -p "$LAB" "$OUT"
printf '%s\n' "LAB=$LAB" "OUT=$OUT" "LAB_PHASE=$phase" >>"$GITHUB_ENV"
echo "U=$U D0=$D (default false) D1=$D (-dDartDefines NODE01_TV_TOOLKIT=true) controller=$GITHUB_SHA" > "$OUT/revisions.txt"
[[ -z "${HC_KEYSTORE:-}" && -z "${HC_PASSWORD:-}" ]] || exit 1
export FLUTTER_ROOT="$(dirname "$(dirname "$(readlink -f "$(command -v flutter)")")")"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
sudo apt-get update -qq; sudo apt-get install -y --no-install-recommends ffmpeg binutils-aarch64-linux-gnu
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "platforms;android-35" "build-tools;35.0.0" "platform-tools" "ndk;27.2.12479018" </dev/null
rustup toolchain install 1.85.1 --profile minimal --target aarch64-linux-android
flutter --no-version-check precache --android
git worktree add --quiet --detach "$LAB/U" "$U"
git worktree add --quiet --detach "$LAB/D" "$D"
# Prove runtime assets, TV, build and dependency inputs equal before sharing them.
# A changed native/TV/runtime/tooling blob requires a re-evaluation, not silent reuse.
# protocol-test.sh is host-only test registration; build and packaging paths must remain byte-identical.
git diff --exit-code "$U" "$D" -- tv shared native tools android/build.gradle android/settings.gradle android/gradle android/app/build.gradle pubspec.yaml pubspec.lock ':!tools/protocol-test.sh'
cd "$LAB/U"
flutter --no-version-check pub get --enforce-lockfile; git diff --exit-code -- pubspec.lock
python3 tools/prepare.py
python3 tools/diagnostic_media.py android/binaries/assets/diagnostic-media
bash tools/build-native-metrics.sh; bash tools/build-byedpi.sh; bash tools/build-online-probe.sh; bash tools/lampac-compat.sh --package-only
aarch64-linux-gnu-strip --strip-unneeded android/binaries/native/arm64-v8a/libflutter.so
(cd android && gradle --no-daemon :tv:assembleRelease :tv:assembleDebug -x lintVitalRelease)
mkdir "$LAB/input"
cp tv/build/outputs/apk/debug/tv-debug.apk "$LAB/input/TV.apk"
cp -a android/binaries "$LAB/D/android/binaries"
mkdir -p "$LAB/D/tv/build/outputs/apk/release/"
cp tv/build/outputs/apk/release/tv-release.apk "$LAB/D/tv/build/outputs/apk/release/"
(cd "$LAB/D" && flutter --no-version-check pub get --enforce-lockfile && git diff --exit-code -- pubspec.lock)
for v in U D0 D1; do
  if [[ "$v" = U ]]; then cd "$LAB/U"; else cd "$LAB/D"; fi
  args=(); if [[ "$v" = D1 ]]; then args+=("-dDartDefines=$(printf %s NODE01_TV_TOOLKIT=true | base64 -w0)");fi
  flutter --no-version-check assemble -dTargetPlatform=android-arm64 -dBuildMode=release -dTargetFile=lib/main.dart -dAndroidArchs=android-arm64 "${args[@]}" --output=build/pre release_android_application
  bash tools/pack.sh
  (cd android && gradle --no-daemon :app:assembleRelease -x lintVitalRelease)
  bash tools/verify.sh > "$OUT/$v-verification.txt"
  cp android/app/build/outputs/apk/release/app-release.apk "$LAB/input/$v.apk"
done
(cd "$LAB/input" && sha256sum *.apk) > "$OUT/apks.sha256"
python3 -B "$GITHUB_WORKSPACE/test/toolkit_card/apks.py" "$LAB/input" "$OUT/apk-members.json"
