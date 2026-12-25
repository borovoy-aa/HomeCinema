#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 tools/prepare-byedpi.py
src=build/byedpi-source
files=(packets.c main.c conev.c proxy.c desync.c mpool.c extend.c node01_gate.c)
args=(); for f in "${files[@]}"; do args+=("$src/$f"); done
common=(-D_DEFAULT_SOURCE -I"$src" -std=c99 -O2 -Wall -Wextra -Wno-unused -Wno-unused-parameter -pedantic)
# Host-only localhost fixture, NEVER packaged. Production omits NODE01_TEST.
cc "${common[@]}" -DNODE01_TEST "${args[@]}" -o build/node01-byedpi-host
python3 test/byedpi_gate_smoke.py build/node01-byedpi-host
ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-$ANDROID_HOME/ndk/27.2.12479018}}"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
test -x "$llvm/aarch64-linux-android26-clang"
out=android/binaries/native/arm64-v8a/libnode_byedpi.so
mkdir -p "$(dirname "$out")" android/binaries/assets/licenses/byedpi
"$llvm/aarch64-linux-android26-clang" "${common[@]}" -fPIE -pie -Wl,-z,max-page-size=16384 "${args[@]}" -o "$out"
"$llvm/llvm-strip" --strip-unneeded "$out"
"$llvm/llvm-readelf" -h "$out" | grep AArch64
"$llvm/llvm-readelf" -l "$out" | grep INTERP
cp "$src/LICENSE" android/binaries/assets/licenses/byedpi/LICENSE
cp native/byedpi/SBOM.json android/binaries/assets/licenses/byedpi/SBOM.json
echo 'Embedded ByeDPI ARM64 pinned executable and notices prepared; no device execution claim.'
