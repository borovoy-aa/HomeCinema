#!/usr/bin/env bash
# All measuring commands go through the pinned CodSpeed CLI. No uploads from
# the baseline worktree, no macro/paid runner and no runtime external services.
set -euo pipefail
a="$(realpath "$1")"; b="$(realpath "$2")"; expected="$3"; out="$(realpath -m "$4")"
baseline=b8fd38d9e00bea25a8e8350c8fa2dc2aa0f29b80
test "$(git -C "$a" rev-parse HEAD)" = "$baseline"
test "$(git -C "$b" rev-parse HEAD)" = "$expected"
test -z "$(git -C "$a" status --porcelain --untracked-files=no)"
test -z "$(git -C "$b" status --porcelain --untracked-files=no)"
mkdir -p "$out"
test -z "$(find "$out" -mindepth 1 -maxdepth 1 -print -quit)"
printf 'A=%s\nB=%s\n' "$baseline" "$expected" > "$out/revisions.txt"
# Verify measured benchmark harness matches between versions. Product code is
# allowed to differ, but benchmark workload/versions may not silently change.
if ! git -C "$b" diff --quiet "$baseline" "$expected" -- bench; then
  git -C "$b" diff --stat "$baseline" "$expected" -- bench > "$out/benchmark-drift.txt"
  echo "Benchmark source/config changed; matched workload comparison unavailable" >&2
  exit 1
fi
codspeed --version | tee "$out/codspeed-version.txt" | grep -F '5.8.3'
codspeed run --help > "$out/codspeed-run-help.txt"
grep -q -- '--profile-folder' "$out/codspeed-run-help.txt"
# --skip-upload is a hidden v5.8.3 argument, source-confirmed; --help may omit.
{ uname -a; lscpu; cat /etc/os-release; rustc --version; cargo --version; java -version; gradle --version; cat /proc/self/cgroup; cat /proc/loadavg; taskset -pc $$; } > "$out/environment.txt" 2>&1
rustc --version | grep -F 'rustc 1.85.1 '
java -version 2>&1 | grep -E 'version "21([."]|-)'
gradle --version | grep -F 'Gradle 8.11.1'
export RUSTUP_TOOLCHAIN=1.85.1
export BENCH_FILTER='(AdbWireBenchmark.push|GuestTarBenchmark.extract|TorrentMagnetBenchmark.javaParser)'
for v in A B; do
  repo="$a"; [[ "$v" = B ]] && repo="$b"
  (
    cd "$repo"
    git ls-tree -r HEAD bench native/metrics android/app/src/main/java/dev/hck/homecinema/{AdbWire.java,GuestTar.java,NativeTorrent.java,TorrentMagnet.java,NativeMetrics.java,ProcSample.java} test/NativeMetricsTest.java > "$out/$v-source-blobs.txt"
    git ls-files -z bench native/metrics android/app/src/main/java/dev/hck/homecinema/{AdbWire.java,GuestTar.java,NativeTorrent.java,TorrentMagnet.java,NativeMetrics.java,ProcSample.java} test/NativeMetricsTest.java | xargs -0 -r sha256sum > "$out/$v-source-sha256.txt"
    # Same production Rust/JNI preparation; do not run standalone benchmarks.
    m="$PWD/build/bench-native"; mkdir -p "$m"
    RUSTFLAGS="--cfg codspeed" cargo build --manifest-path bench/rust/Cargo.toml --release --locked --target-dir "$m/cpu"
    cargo build --release --locked --manifest-path native/metrics/Cargo.toml --target-dir "$m"
    cc -shared -fPIC -O2 -Wl,--gc-sections -Wl,--exclude-libs,ALL -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" native/metrics/jni.c "$m/release/libnode01_metrics.a" -lpthread -ldl -lm -lrt -lutil -o "$m/libnode_metrics.so"
    bash bench/prepare-jmh.sh
    git -C build/codspeed-jvm rev-parse HEAD > "$out/$v-jmh-pin.txt"
    git -C build/codspeed-jvm submodule status --recursive > "$out/$v-jmh-submodules.txt"
    gradle -p bench jmhJar
    sha256sum "$m/cpu/release/metrics" "$m/libnode_metrics.so" > "$out/$v-binary-sha256.txt"
  ) > "$out/$v-preparation.log" 2>&1
done
cmp "$out/A-source-blobs.txt" "$out/B-source-blobs.txt"
cmp "$out/A-source-sha256.txt" "$out/B-source-sha256.txt"
cmp "$out/A-jmh-pin.txt" "$out/B-jmh-pin.txt"
cmp "$out/A-jmh-submodules.txt" "$out/B-jmh-submodules.txt"

# Local skip-upload keeps the raw CodSpeed profile. A/B per Rust instrument;
# ABBA for Walltime to control first/last order. The existing JMH settings
# contain 3x1s warmups, 5x1s measured iterations, fork=1.
fail=0
run_one() {
  local mode="$1" v="$2" tag="$3" repo="$a" command="./build/bench-native/cpu/release/metrics"
  [[ "$v" = B ]] && repo="$b"
  [[ "$mode" = walltime ]] && command="gradle -p bench jmh --rerun"
  local dest="$out/$tag"
  mkdir -p "$dest/profile"
  { date -u +%FT%TZ; cat /proc/loadavg; taskset -pc $$; grep -m1 '^model name' /proc/cpuinfo; } > "$dest/runner-before.txt"
  local status=0
  (
    cd "$repo"
    export CODSPEED_CARGO_WORKSPACE_ROOT="$repo"
    # One shell command matches the official action's invocation.
    codspeed run --skip-upload --mode "$mode" --profile-folder "$dest/profile" --show-full-output -- "$command"
  ) > "$dest/codspeed.log" 2>&1 || status=$?
  printf '%s\n' "$status" > "$dest/exit-code.txt"
  { date -u +%FT%TZ; cat /proc/loadavg; } > "$dest/runner-after.txt"
  sudo chown -R "$(id -u):$(id -g)" "$dest"
  find "$dest/profile" -type f -size +0c -printf '%P\t%s\n' | sort > "$dest/profile-files.tsv"
  if [[ "$status" != 0 || ! -s "$dest/profile-files.tsv" ]]; then
    echo "$tag unavailable (exit $status, profile files below)" >&2
    tail -40 "$dest/codspeed.log" >&2
    fail=1
  fi
}
# Prioritize the seven incomparable walltime measurements. No concurrent
# benchmark processes in this job; warmup stays part of each CodSpeed run.
run_one walltime A walltime-1-A
run_one walltime B walltime-2-B
run_one walltime B walltime-3-B
run_one walltime A walltime-4-A
exit "$fail"
