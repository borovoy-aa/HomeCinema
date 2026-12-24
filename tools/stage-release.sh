#!/usr/bin/env bash
# Prepare only; never publish by itself. Requires an actual owner-signed APK.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME}"
bt="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}"
apk=android/app/build/outputs/apk/release/app-release.apk
tv=tv/build/outputs/apk/release/tv-release.apk
owner=283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537
for f in "$apk" "$tv"; do
    cert="$("$bt/apksigner" verify --print-certs "$f" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}')"
    [[ "$cert" == "$owner" ]] || { echo "Refusing non-owner certificate"; exit 1; }
done
unzip -p "$apk" assets/tv.apk | cmp "$tv" -
badging="$("$bt/aapt" dump badging "$apk")"
tvbadging="$("$bt/aapt" dump badging "$tv")"
code="$(sed -n "s/^package: name='dev.hck.homecinema' versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging")"
tvcode="$(sed -n "s/^package: name='dev.hck.tv' versionCode='\([0-9]*\)'.*/\1/p" <<<"$tvbadging")"
[[ "$code" =~ ^[1-9][0-9]*$ && "$code" == "$tvcode" ]] || { echo "Invalid phone or TV package/version"; exit 1; }
mkdir -p build/owner-release
dest="build/owner-release/NODE01-$code-arm64.apk"
cp "$apk" "$dest"
sha256sum "$dest"
echo "Ready for manual GitHub Release after review: $dest"
