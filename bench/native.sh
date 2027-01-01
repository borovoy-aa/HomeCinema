#!/usr/bin/env bash
# Linux host only. No NDK, APK, device, secrets or production manifest changes.
set -euo pipefail
cd "$(dirname "$0")/.."
rustc --version | grep -F 'rustc 1.85.1 '
out="$PWD/build/bench-native"
mkdir -p "$out"
case "${1:-}" in
  rust)
    # Instrument just this separate Cargo project, never the Android staticlib.
    RUSTFLAGS="--cfg codspeed" cargo build --manifest-path bench/rust/Cargo.toml \
      --release --locked --target-dir "$out/cpu"
    CODSPEED_CARGO_WORKSPACE_ROOT="$PWD" "$out/cpu/release/metrics"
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
