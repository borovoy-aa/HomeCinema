#!/usr/bin/env bash
# Linux host only. No NDK, APK, device, secrets or production manifest changes.
set -euo pipefail
cd "$(dirname "$0")/.."
rustc --version | grep -F 'rustc 1.85.1 '
out="$PWD/build/bench-native"
mkdir -p "$out"
case "${1:-}" in
  rust)
    # Supply a crate-local entry point without exposing private parsers or
    # adding a dependency to the shipped staticlib. Never edit the originals.
    src=$(mktemp -d "$out/src.XXXXXXXX")
    trap 'rm -rf "$src"' EXIT
    cp native/metrics/src/*.rs "$src/"
    printf '\n' >> "$src/lib.rs"
    cat bench/metrics.rs >> "$src/lib.rs"
    rustc --edition=2021 --crate-name node01_bench --crate-type bin \
        -C opt-level=s -C codegen-units=1 -C lto -C panic=abort -C debuginfo=1 \
        "$src/lib.rs" -o "$out/metrics"
    for case_name in uid-stream uid-fast proc-stat metadata pulse; do
      "$out/metrics" "$case_name"
    done
    ;;
  jni)
    : "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
    cargo build --release --locked --manifest-path native/metrics/Cargo.toml --target-dir "$out"
    cc -shared -fPIC -O2 -Wl,--gc-sections -Wl,--exclude-libs,ALL \
      -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" native/metrics/jni.c \
      "$out/release/libnode01_metrics.a" -lpthread -ldl -lm -lrt -lutil -o "$out/libnode_metrics.so"
    javac -d "$out" android/app/src/main/java/dev/hck/homecinema/{NativeMetrics,ProcSample}.java test/NativeMetricsTest.java
    java -ea -Djava.library.path="$out" -cp "$out" dev.hck.homecinema.NativeMetricsTest "$(id -u)" native
    ;;
  *) echo "Usage: bash bench/native.sh rust|jni" >&2; exit 2 ;;
esac
