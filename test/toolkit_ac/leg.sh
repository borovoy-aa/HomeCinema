#!/usr/bin/env bash
# One A or C leg. Fresh userdata and service databases. Never contact an actual TV.
set -euo pipefail
leg=${1:?}; mode=${2:?}; [[ "$leg" =~ ^(0[1-9]|10)-[AC]$ && "$mode" =~ ^(full|smoke|trace)$ ]]
v=${leg: -1}; d="$LAB/$v"; dest="$OUT/$leg"; ns=node01-toolkit-ac
mkdir "$dest"; cd "$d"
test ! -e build/acceptance-soak
mkdir -p build/acceptance-soak/smoke build/tv-hub-emulator
# Keep memory, network and video parameters identical. Bind only local synthetic endpoints.
sudo ip netns add "$ns"; sudo ip -n "$ns" link set lo up
search_pid=; tv_pid=
cleanup() {
  rc=$?; trap - EXIT; set +e
  [[ -z "$search_pid" ]] || sudo kill -- -"$search_pid" 2>/dev/null
  [[ -z "$tv_pid" ]] || sudo kill -- -"$tv_pid" 2>/dev/null
  for p in $(sudo ip netns pids "$ns"); do sudo kill "$p" 2>/dev/null; done
  sudo ip netns del "$ns"
  sudo chown -R "$USER":"$(id -gn)" build/acceptance-soak
  python3 "$GITHUB_WORKSPACE/test/toolkit_ac/capture.py" build/acceptance-soak "$dest" "$leg" "$mode" "$rc" || rc=1
  # Preserve raw logs only locally on runner (never ship secrets).
  mv build/acceptance-soak "$LAB/raw-$leg"
  exit "$rc"
}
trap cleanup EXIT
family=smoke; [[ "$mode" != full ]] || family=both
setsid bash tools/real-prowlarr-fixture.sh "$PWD/build/acceptance-soak" "$family" > "$LAB/search-$leg.log" 2>&1 &
search_pid=$!
# As in the accepted C soak, grant access on this disposable CI runner
# immediately before the VM launch (the SDK/apt preparation happened earlier).
test -c /dev/kvm
printf 'before %s\n' "$(stat -c 'mode=%a owner_uid=%u owner_gid=%g' /dev/kvm)" > build/acceptance-soak/boot-stages.txt
sudo chmod a+rw /dev/kvm
printf 'after %s\n' "$(stat -c 'mode=%a owner_uid=%u owner_gid=%g' /dev/kvm)" >> build/acceptance-soak/boot-stages.txt
# Suppress inherited credentials/environment in the isolated TV namespace.
setsid sudo ip netns exec "$ns" sudo -u "$USER" env -i HOME="$HOME" USER="$USER" PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH" ANDROID_HOME="$ANDROID_HOME" ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}" ANDROID_AVD_HOME="$ANDROID_AVD_HOME" JAVA_HOME="$JAVA_HOME" NODE01_EMULATOR_KIND=tv NODE01_FIXED_CLIP="$LAB/fixed.mp4" NODE01_FIXED_SHA="$(cut -d' ' -f1 "$OUT/media.sha256")" TRACE_CONFIG="$LAB/trace/startup.pbtxt" MODE="$mode" bash "$GITHUB_WORKSPACE/test/toolkit_ac/tv-leg.sh" >"$LAB/tv-$leg.log" 2>&1 &
tv_pid=$!
# If one side fails, stop its partner, do not wait an hour for a doomed leg.
rc=0; wait -n -p done_pid "$search_pid" "$tv_pid" || rc=$?
if [[ "$done_pid" = "$search_pid" ]]; then search_pid=; other=$tv_pid; else tv_pid=; other=$search_pid; fi
if [[ "$rc" != 0 ]]; then
  # Redact human-readable errors: never copy fixture URLs/keys or private command bodies into artifacts.
  grep -Eo 'AssertionError|TimeoutError|ConnectionError|RuntimeError|ValueError|CalledProcessError|Traceback|command not found|No such file or directory' "$LAB/"{tv,search}"-$leg.log" | tail -20 >&2 || true
  exit "$rc"
fi
wait "$other"
search_pid=;tv_pid=
sudo chown -R "$USER":"$(id -gn)" build/acceptance-soak
if [[ "$mode" = full ]]; then python3 test/acceptance/summarize.py; fi
if [[ "$mode" = trace ]]; then
  t="$dest/trace-$v"; mkdir "$t"
  cp build/acceptance-soak/smoke/startup.pftrace "$t/startup.pftrace"
  p="$(cat build/acceptance-soak/smoke/trace-pid.txt)"; [[ "$p" =~ ^[1-9][0-9]{0,7}$ ]]
  printf '{"version":"%s","processAfterLaunch":"%s","outcome":"ok"}\n' "$v" "$p" > "$dest/traced.jsonl"
  python3 -B "$LAB/trace/analyze_trace.py" --processor "$LAB/trace/tp" --evidence "$dest"
fi
