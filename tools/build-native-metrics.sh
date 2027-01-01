#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
toolchain=1.85.1
ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-$ANDROID_HOME/ndk/27.2.12479018}}"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
test -x "$llvm/aarch64-linux-android26-clang"
rustup run "$toolchain" rustc --version
export CARGO_TARGET_DIR="$(pwd)/build/native-metrics"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$llvm/aarch64-linux-android26-clang"
cargo +"$toolchain" test --locked --manifest-path native/metrics/Cargo.toml
cargo +"$toolchain" build --locked --release --manifest-path native/metrics/Cargo.toml
host="$CARGO_TARGET_DIR/host-test"; mkdir -p "$host" "$host/empty"
cc -shared -fPIC -O2 -Wl,--gc-sections -Wl,--exclude-libs,ALL \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" native/metrics/jni.c \
  "$CARGO_TARGET_DIR/release/libnode01_metrics.a" -lpthread -ldl -lm -lrt -lutil -o "$host/libnode_metrics.so"
javac -d "$host" android/app/src/main/java/dev/hck/homecinema/NativeMetrics.java android/app/src/main/java/dev/hck/homecinema/ProcSample.java test/NativeMetricsTest.java \
  android/app/src/main/java/dev/hck/homecinema/MetricsRate.java android/app/src/main/java/dev/hck/homecinema/ModuleMetrics.java test/ModuleMetricsTest.java \
  android/app/src/main/java/dev/hck/homecinema/NativeTorrent.java android/app/src/main/java/dev/hck/homecinema/TorrentMagnet.java test/NativeTorrentTest.java \
  android/app/src/main/java/dev/hck/homecinema/HealthPolicy.java android/app/src/main/java/dev/hck/homecinema/HealthGuard.java test/HealthPolicyTest.java \
  android/app/src/main/java/dev/hck/homecinema/TvToolbox.java android/app/src/main/java/dev/hck/homecinema/TvToolboxCache.java test/TvToolboxTest.java \
  android/app/src/main/java/dev/hck/homecinema/TvChange.java test/TvChangeTest.java \
  android/app/src/main/java/dev/hck/homecinema/TvRemoteSession.java android/app/src/main/java/dev/hck/homecinema/RemoteInput.java test/TvRemoteSessionTest.java test/pr04_lab/Pr04RemoteLab.java \
  android/app/src/main/java/dev/hck/homecinema/PulseReport.java android/app/src/main/java/dev/hck/homecinema/NetworkCheck.java android/app/src/main/java/dev/hck/homecinema/GuestDnsPlan.java test/PulseReportTest.java
java -ea -cp "$host" dev.hck.homecinema.ModuleMetricsTest
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.NativeMetricsTest "$(id -u)"
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.NativeMetricsTest "$(id -u)" native
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.NativeTorrentTest
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.NativeTorrentTest native
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.HealthPolicyTest
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.HealthPolicyTest native
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.TvToolboxTest
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.TvToolboxTest native
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.TvChangeTest
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.TvChangeTest native
# PR04: exercise the retained lifecycle and guarded rollback with real host JNI.
for pass in 1 2 3; do
  java -ea -cp "$host" dev.hck.homecinema.TvRemoteSessionTest
  java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.TvChangeTest
  java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.TvChangeTest native
  java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.Pr04RemoteLab
done
java -ea -Djava.library.path="$host/empty" -cp "$host" dev.hck.homecinema.PulseReportTest
java -ea -Djava.library.path="$host" -cp "$host" dev.hck.homecinema.PulseReportTest native
cargo +"$toolchain" build --locked --release --target aarch64-linux-android --manifest-path native/metrics/Cargo.toml
mkdir -p android/binaries/native/arm64-v8a
"$llvm/aarch64-linux-android26-clang" -shared -fPIC -O2 -Wl,--gc-sections -Wl,--exclude-libs,ALL \
  native/metrics/jni.c "$CARGO_TARGET_DIR/aarch64-linux-android/release/libnode01_metrics.a" \
  -ldl -lm -llog -o android/binaries/native/arm64-v8a/libnode_metrics.so
"$llvm/llvm-strip" --strip-unneeded android/binaries/native/arm64-v8a/libnode_metrics.so
"$llvm/llvm-readelf" -h android/binaries/native/arm64-v8a/libnode_metrics.so | grep 'AArch64'
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_NativeMetrics_collectNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_NativeTorrent_scanNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_HealthPolicy_evaluateNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_TvToolbox_parseNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_TvToolbox_keyNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_TvChange_checkNative
"$llvm/llvm-nm" -D android/binaries/native/arm64-v8a/libnode_metrics.so | grep Java_dev_hck_homecinema_PulseReport_analyzeNative
du -h android/binaries/native/arm64-v8a/libnode_metrics.so
license_dir="$(rustc +"$toolchain" --print sysroot)/share/doc/rust"
mkdir -p android/binaries/assets/licenses/rust
cp "$license_dir/LICENSE-MIT" "$license_dir/LICENSE-APACHE" android/binaries/assets/licenses/rust/
