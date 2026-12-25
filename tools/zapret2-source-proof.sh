#!/usr/bin/env bash
# Isolated build proof, never package or execute the rooted binary.
set -euo pipefail
ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_HOME:?}/ndk/27.2.12479018}}"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
test -x "$llvm/aarch64-linux-android26-clang"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
repo="$(cd "$(dirname "$0")/.." && pwd)"
cd "$tmp"
fetch() {
    curl -fLsS --max-time 90 --max-filesize 33554432 "$1" -o "$3"
    printf '%s  %s\n' "$2" "$3" | sha256sum -c -
}
fetch https://codeload.github.com/bol-van/zapret2/tar.gz/7ed891086e276c9b749825d4d4b4d4e23180a593 23b0670ef9227b990df8136c36bf6bf2530a668f0629830d2ff72eb28e4aef62 zapret.tar.gz
fetch https://codeload.github.com/openresty/luajit2/tar.gz/refs/tags/v2.1-20250826 5a49743ad6ce4b7f19aac71b55a08052c1feb62750f051982082c12bf62f39c0 luajit.tar.gz
fetch https://www.netfilter.org/pub/libnfnetlink/libnfnetlink-1.0.2.tar.bz2 b064c7c3d426efb4786e60a8e6859b82ee2f2c5e49ffeea640cfe4fe33cbc376 libnfnetlink.tar.bz2
fetch https://www.netfilter.org/pub/libmnl/libmnl-1.0.5.tar.bz2 274b9b919ef3152bfb3da3a13c950dd60d6e2bcd54230ffeca298d03b40d0525 libmnl.tar.bz2
fetch https://www.netfilter.org/pub/libnetfilter_queue/libnetfilter_queue-1.0.5.tar.bz2 f9ff3c11305d6e03d81405957bdc11aea18e0d315c3e3f48da53a24ba251b9f5 libnetfilter_queue.tar.bz2
for f in zapret.tar.gz luajit.tar.gz; do tar -xzf "$f"; done
for f in lib*.tar.bz2; do tar -xjf "$f"; done
src="$tmp/zapret2-7ed891086e276c9b749825d4d4b4d4e23180a593"
python3 "$repo/tools/patch-zapret2-proof.py" "$src/nfq2/nfqws.c"
python3 "$repo/tools/test-zapret2-nfq.py" "$src/nfq2/nfqws.c"
deps="$tmp/deps"; mkdir "$deps"
export CC="$llvm/aarch64-linux-android26-clang"
export AR="$llvm/llvm-ar" AS="$CC" LD="$llvm/ld.lld" RANLIB="$llvm/llvm-ranlib" STRIP="$llvm/llvm-strip"
export PKG_CONFIG_PATH="$deps/lib/pkgconfig"
flags="-Oz -ffunction-sections -fdata-sections"
ldflags="-Wl,--gc-sections -Wl,-z,max-page-size=16384"
(
    cd luajit2-2.1-20250826
    make BUILDMODE=static XCFLAGS=-DLUAJIT_DISABLE_FFI HOST_CC=cc CROSS= CC="$CC" TARGET_AR="$AR rcus" TARGET_STRIP="$STRIP" TARGET_CFLAGS="$flags" TARGET_LDFLAGS="$ldflags" -j2
    make install PREFIX= DESTDIR="$deps"
)
patch -p1 -d libnetfilter_queue-1.0.5 -i "$src/.github/workflows/libnetfilter_queue-android.patch"
for d in libmnl-1.0.5 libnfnetlink-1.0.2 libnetfilter_queue-1.0.5; do
    (cd "$d"; CFLAGS="$flags -Wno-implicit-function-declaration" LDFLAGS="$ldflags" ./configure --prefix= --host=aarch64-linux-android --enable-static --disable-shared --disable-dependency-tracking; make install -j2 DESTDIR="$deps")
    for pc in "$deps"/lib/pkgconfig/*.pc; do sed -i "s|^prefix=.*|prefix=$deps|g" "$pc"; done
done
CFLAGS="-DZAPRET_GH_VER=v1.0.9 -DZAPRET_GH_HASH=7ed891086e276c9b749825d4d4b4d4e23180a593 -I$deps/include" LDFLAGS="-L$deps/lib $ldflags"   make -C "$src" LUA_JIT=1 LUA_CFLAGS="-I$deps/include/luajit-2.1" LUA_LIB="-L$deps/lib -lluajit-5.1" -j2 android
out="$src/binaries/my/nfqws2"
test -s "$out"
"$llvm/llvm-readelf" -h "$out" | grep AArch64
"$llvm/llvm-readelf" -l "$out" | grep INTERP
sha256sum "$out"
echo "Pinned source cross-compile proof only; no binary uploaded, packaged or run."
