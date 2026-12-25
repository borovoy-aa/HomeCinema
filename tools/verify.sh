#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
bt="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}"
app=android/app/build/outputs/apk/release/app-release.apk
tv=tv/build/outputs/apk/release/tv-release.apk
python3 tools/verify-version.py "$bt/aapt" "$app" "$tv"
signature() {
    "$bt/apksigner" verify --print-certs "$1" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}'
}
phone_sig="$(signature "$app")"
tv_sig="$(signature "$tv")"
test -n "$phone_sig" && test "$phone_sig" = "$tv_sig" || exit 1
echo "Signing certificate SHA-256 $phone_sig"
if [[ -n "${HC_KEYSTORE:-}" ]]; then
    owner=283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537
    [[ "$phone_sig" == "$owner" ]] || { echo "Owner signing certificate mismatch"; exit 1; }
fi
unzip -p "$app" assets/tv.apk | cmp "$tv" -
unzip -p "$app" lib/arm64-v8a/libapp.so | cmp build/pre/app.so -
unzip -p "$app" lib/arm64-v8a/libtorrserver.so | cmp android/binaries/native/arm64-v8a/libtorrserver.so -
unzip -p "$app" lib/arm64-v8a/libnode_metrics.so | cmp android/binaries/native/arm64-v8a/libnode_metrics.so -
unzip -p "$app" lib/arm64-v8a/libnode_byedpi.so | cmp android/binaries/native/arm64-v8a/libnode_byedpi.so -
for f in LICENSE SBOM.json; do
    unzip -p "$app" "assets/licenses/byedpi/$f" | cmp "android/binaries/assets/licenses/byedpi/$f" -
done
for f in LICENSE-MIT LICENSE-APACHE; do
    unzip -p "$app" "assets/licenses/rust/$f" | cmp "android/binaries/assets/licenses/rust/$f" -
done
for bin in libproot.so libproot-loader.so libproot-loader32.so; do
    unzip -p "$app" "lib/arm64-v8a/$bin" | cmp "android/binaries/native/arm64-v8a/$bin" -
done
unzip -p "$app" assets/alpine-rootfs.bin | cmp android/binaries/assets/alpine-rootfs.bin -
for file in HomeCinema.OnlineProbe.dll HomeCinema.OnlineProbe.runtimeconfig.json HomeCinema.OnlineProbe.deps.json; do
    unzip -p "$app" "assets/runtime/online-probe/$file" | cmp "android/binaries/assets/runtime/online-probe/$file" -
done
for file in lampac-core.zip lampac-core.sha256; do
    unzip -p "$app" "assets/runtime/$file" | cmp "android/binaries/assets/runtime/$file" -
done
for file in android/binaries/assets/diagnostic-media/*; do
    unzip -p "$app" "assets/diagnostic-media/$(basename "$file")" | cmp "$file" -
done
sha256sum "$app" "$tv"
