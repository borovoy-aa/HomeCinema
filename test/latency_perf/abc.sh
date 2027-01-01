#!/usr/bin/env bash
# Standard hosted runner only; bench profiles remain local (no CodSpeed upload).
set -euo pipefail
A=6f7a59b3ab1a161266c6886a45f1c08f8800a3a6
B=bf8ff98972111dbf9a067d75a2721cecb2d533e1
C="${1:?final exact SHA}"; ROOT="$(realpath "${2:?worktrees parent containing A B C}")"
OUT="$(realpath -m "${3:?empty output directory}")"
[[ "$C" =~ ^[0-9a-f]{40}$ ]]
mkdir -p "$OUT"; test -z "$(ls -A "$OUT")"
test "$C" != "$A"; test "$C" != "$B"
: "${RUNNER_TEMP:?}" "${JAVA_HOME:?}"
DRY="${NODE01_VERIFY_ONLY:-0}"
export RUSTUP_TOOLCHAIN=1.85.1
unset BENCH_FILTER
for v in A B C; do
  repo="$ROOT/$v"; test "$(git -C "$repo" rev-parse HEAD)" = "${!v}"
  test -z "$(git -C "$repo" status --porcelain --untracked-files=no)"
  git -C "$repo" ls-tree -r HEAD -- bench > "$OUT/$v-harness.txt"
  git -C "$repo" ls-tree -r HEAD -- bench native/metrics android/app/src/main/java/dev/hck/homecinema/{AdbWire.java,GuestTar.java,NativeTorrent.java,TorrentMagnet.java,NativeMetrics.java,ProcSample.java} test/NativeMetricsTest.java > "$OUT/$v-sources.txt"
  test -s "$OUT/$v-harness.txt"; test -s "$OUT/$v-sources.txt"
  printf '%s %s\n' "$v" "${!v}" >> "$OUT/revisions.txt"
done
for v in B C; do cmp "$OUT/A-harness.txt" "$OUT/$v-harness.txt"; done
cmp "$OUT/A-sources.txt" "$OUT/B-sources.txt"
for mode in memory simulation walltime; do
  for row in ABC BCA CAB; do
    for i in 0 1 2; do printf '%s %s %s\n' "$mode" "$row" "${row:i:1}"; done
  done
done > "$OUT/schedule.tsv"
if [[ "$DRY" == 1 ]]; then exit 0; fi
codspeed --version | grep -F '5.8.3'
{ uname -a; lscpu; cat /etc/os-release; rustc --version; java -version; gradle --version; codspeed --version; } > "$OUT/environment.txt" 2>&1
grep -F 'rustc 1.85.1 ' "$OUT/environment.txt"; grep -F 'Gradle 8.11.1' "$OUT/environment.txt"; grep -E 'version "21([."]|-)' "$OUT/environment.txt"
CACHEDIR="$(mktemp -d "$RUNNER_TEMP/node01-memory-cache.XXXXXXXX")"
for v in A B C; do (
  cd "$ROOT/$v"; m="$PWD/build/bench-native"; mkdir -p "$m"
  RUSTFLAGS="--cfg codspeed" cargo build --manifest-path bench/rust/Cargo.toml --release --locked --target-dir "$m/cpu"
  cargo build --release --locked --manifest-path native/metrics/Cargo.toml --target-dir "$m"
  cc -shared -fPIC -O2 -Wl,--gc-sections -Wl,--exclude-libs,ALL -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" native/metrics/jni.c "$m/release/libnode01_metrics.a" -lpthread -ldl -lm -lrt -lutil -o "$m/libnode_metrics.so"
  bash bench/prepare-jmh.sh; gradle -p bench jmhJar
  git -C build/codspeed-jvm rev-parse HEAD > "$OUT/$v-jmh-pin"
  git -C build/codspeed-jvm submodule status --recursive >> "$OUT/$v-jmh-pin"
  sha256sum "$m/cpu/release/metrics" "$m/libnode_metrics.so" > "$OUT/$v-binaries.sha256"
  ) > "$OUT/$v-build.log" 2>&1
done
for v in B C; do cmp "$OUT/A-jmh-pin" "$OUT/$v-jmh-pin"; done
fail=0
while read -r mode row v; do
  dest="$OUT/$mode-$row-$v"; mkdir -p "$dest/profile"
  status=0
  (
    cd "$ROOT/$v"; export CODSPEED_CARGO_WORKSPACE_ROOT="$PWD"
    cmd='./build/bench-native/cpu/release/metrics'
    [[ "$mode" != memory ]] || export XDG_CACHE_HOME="$CACHEDIR"
    [[ "$mode" != walltime ]] || cmd='gradle -p bench jmh --rerun'
    cat /proc/loadavg > "$dest/loadavg.txt"; date -u +%FT%TZ > "$dest/start-utc.txt"
    codspeed run --skip-upload --mode "$mode" --profile-folder "$dest/profile" --show-full-output -- "$cmd"
  ) > "$dest/cli.log" 2>&1 || status=$?
  echo "$status" > "$dest/status"; date -u +%FT%TZ > "$dest/end-utc.txt"
  if [[ "$status" != 0 ]]; then fail=1; tail -8 "$dest/cli.log" >&2; fi
done < "$OUT/schedule.tsv"
exit "$fail"
