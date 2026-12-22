#!/usr/bin/env bash
set -euo pipefail
mkdir -p android/binaries/assets
cp tv/build/outputs/apk/release/tv-release.apk android/binaries/assets/tv.apk
cp build/pre/app.so android/binaries/native/arm64-v8a/libapp.so
rm -rf android/binaries/assets/flutter_assets
cp -R build/pre/flutter_assets android/binaries/assets/
